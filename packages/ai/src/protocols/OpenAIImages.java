package opencode.ai.protocols;

// Port of ai/src/protocols/openai-images.ts (`export const OpenAIImages = { protocol, pixelSize, api, variant }`).
//
// OpenAI Images: generation as JSON, edits as multipart uploads or JSON references, streamed partial images as SSE.
// The responses are read through Jackson; the field rules of the TS Schema structs are checked by hand.

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Effect;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import opencode.ai.Api;
import opencode.ai.Image;
import opencode.ai.Image.ImageEvent;
import opencode.ai.Image.ImageRequest;
import opencode.ai.Media;
import opencode.ai.route.Media.Addressed;
import opencode.ai.ProviderError;
import opencode.ai.protocols.utils.ImageSizing;
import opencode.ai.protocols.utils.MediaInput;
import opencode.ai.protocols.utils.MediaUsage;
import opencode.ai.route.Framing;
import opencode.ai.route.MediaProtocol;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Options;

public final class OpenAIImages {
    private OpenAIImages() {}

    public static final String DEFAULT_BASE_URL = "https://api.openai.com/v1";
    public static final String PATH = "/images/generations";
    public static final String EDIT_PATH = "/images/edits";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    static final MediaProtocol.Identity ROUTE = MediaProtocol.identity("openai-images", "OpenAI Images", "openai");

    /** Multipart field names the route owns; {@code http.body} overlays cannot smuggle replacements for them. */
    static final Set<String> RESERVED_FORM_FIELDS = Set.of("model", "prompt", "image", "image[]", "images", "mask");

    private static final Set<String> EVENT_TYPES = Set.of(
            "image_generation.partial_image", "image_edit.partial_image",
            "image_generation.completed", "image_edit.completed", "error");

    /**
     * How input images travel. {@code edits} is OpenAI's {@code /images/edits}, uploading owned bytes as multipart;
     * {@code json-edits} sends every edit there as JSON with data URLs; {@code references} keeps every request on
     * {@code /images/generations} and lists them as {@code input_references}.
     */
    public enum OpenAIImageInput {
        EDITS("edits"), JSON_EDITS("json-edits"), REFERENCES("references");

        private final String wire;

        OpenAIImageInput(String wire) {
            this.wire = wire;
        }

        public String wire() {
            return wire;
        }
    }

    /** {@code OpenAIImageSizing}: the body fields {@code aspect} and {@code resolution} lower to, or null (undefined). */
    @FunctionalInterface
    public interface OpenAIImageSizing {
        Map<String, Object> apply(ImageRequest request);
    }

    /** {@code fromRequest}'s two options: the sizing and the input-image mode. */
    record Variant(OpenAIImageSizing sizing, OpenAIImageInput imageInput) {}

    /** Parser state: how many images completed, the rendered settings, and the native usage. */
    public record State(int completed, String format, String size, String quality, String background, JsonNode usage) {}

    /** A non-streamed response document, read when the frame arrives. */
    public record Document(String document) {}

    /** Sizes a model takes as a fixed list, or the limits it takes for free width and height. */
    static Object sizes(String model) {
        String id = model.substring(model.lastIndexOf('/') + 1);
        if (id.startsWith("dall-e-2")) return List.of(new ImageSizing.Size(256, 256), new ImageSizing.Size(512, 512),
                new ImageSizing.Size(1024, 1024));
        if (id.startsWith("dall-e-3")) return List.of(new ImageSizing.Size(1024, 1024),
                new ImageSizing.Size(1792, 1024), new ImageSizing.Size(1024, 1792));
        if (Pattern.compile("^(gpt-image-1|chatgpt-image)").matcher(id).find())
            return List.of(new ImageSizing.Size(1024, 1024), new ImageSizing.Size(1536, 1024),
                    new ImageSizing.Size(1024, 1536));
        if (id.startsWith("gpt-image-"))
            return new ImageSizing.Limits(16, null, 3840.0, 655_360.0, 8_294_400.0, 3.0);
        return ImageSizing.Limits.multipleOf(16);
    }

    /** The {@code size} an aspect and resolution lower to, for OpenAI's own models. */
    public static final OpenAIImageSizing pixelSize = request -> {
        if (!ImageSizing.isRequested(new ImageSizing.Shape(request.aspect(), request.resolution()))) return null;
        ImageSizing.Shape shape = new ImageSizing.Shape(request.aspect(), request.resolution());
        Object options = sizes(request.model().id());
        ImageSizing.Size size = options instanceof ImageSizing.Limits limits
                ? ImageSizing.fit(shape, limits)
                : ImageSizing.nearest(shape, castSizes(options));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("size", (long) size.width() + "x" + (long) size.height());
        return out;
    };

    @SuppressWarnings("unchecked")
    private static List<ImageSizing.Size> castSizes(Object options) {
        return (List<ImageSizing.Size>) options;
    }

    /** {@code streamOptions}: streams need one image, and send {@code partial_images} (default 2). */
    static Effect<Map<String, Object>, AIError> streamOptions(Addressed<ImageRequest> addressed) {
        if (addressed.mode() != MediaProtocol.Mode.STREAM) return Effect.succeed(null);
        ImageRequest request = addressed.base();
        if (request.n() != null && request.n() > 1)
            return Effect.fail(ROUTE.unsupported("media.n",
                    ROUTE.name() + " streams one image; use Image.generate for n=" + request.n()));
        Object partial = request.native_() == null ? null : request.native_().get("partialImages");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("stream", true);
        out.put("partial_images", partial instanceof Number n ? n.intValue() : 2);
        return Effect.succeed(out);
    }

    static boolean isEdit(ImageRequest request) {
        return request.images() != null && !request.images().isEmpty();
    }

    static boolean isInline(Media.Asset asset) {
        return asset.source() instanceof Media.BytesSource || asset.source() instanceof Media.Base64Source;
    }

    /** The JSON reference for an input: {@code file_id} for this provider's ref, {@code image_url} otherwise. */
    static Effect<Map<String, Object>, AIError> reference(Media.Asset asset, String provider) {
        return Shared.mediaReference(asset, provider, ROUTE.name()).map(item -> "ref".equals(item.type())
                ? Map.<String, Object>of("file_id", item.value())
                : Map.<String, Object>of("image_url", item.value()));
    }

    /** {@code nativeOptions}: the provider-native fields, with the common output fields renamed. */
    static Map<String, Object> nativeOptions(Map<String, Object> options) {
        if (options == null) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("output_compression", options.get("outputCompression"));
        out.put("output_format", options.get("outputFormat"));
        for (Map.Entry<String, Object> entry : options.entrySet()) {
            String key = entry.getKey();
            if (Set.of("outputCompression", "outputFormat", "partialImages", "mask").contains(key)) continue;
            out.put(key, entry.getValue());
        }
        // `response_format: null` (or absent) is undefined here, so the body omits the field.
        out.put("response_format", options.get("response_format"));
        return out;
    }

    /** {@code fromRequest}: the JSON or multipart body for this request and input mode. */
    static Effect<MediaProtocol.Body, AIError> fromRequest(Addressed<ImageRequest> addressed, Variant options) {
        ImageRequest request = addressed.base();
        List<Media.Asset> images = request.images() == null ? List.of() : request.images();
        Media.Asset mask = request.native_() == null ? null
                : request.native_().get("mask") instanceof Media.Asset asset ? asset : null;
        if (options.imageInput() == OpenAIImageInput.REFERENCES && mask != null)
            return Effect.fail(ROUTE.unsupported("media.mask", request.model().provider() + " image edits take no mask"));
        if (mask != null && images.isEmpty())
            return Effect.fail(Shared.invalidRequest("An OpenAI image mask requires at least one input image"));
        if (request.native_() != null && request.native_().get("size") != null
                && ImageSizing.isRequested(new ImageSizing.Shape(request.aspect(), request.resolution())))
            return Effect.fail(Shared.invalidRequest(
                    "OpenAI native.size replaces aspect and resolution; set one or the other"));
        return streamOptions(addressed).flatMap(stream -> {
            Map<String, Object> head = new LinkedHashMap<>();
            if (request.n() != null) head.put("n", request.n());
            Map<String, Object> sized = options.sizing().apply(request);
            if (sized != null) head.putAll(sized);
            if (stream != null) head.putAll(stream);
            Map<String, Object> fields = Options.mergeJsonRecords(head, nativeOptions(request.native_()),
                    httpBody(request));
            if (options.imageInput() == OpenAIImageInput.REFERENCES) {
                return Effect.forEach(images, image -> Shared.mediaReference(image, null, ROUTE.name())).map(refs -> {
                    List<Map<String, Object>> inputs = new ArrayList<>();
                    for (Shared.MediaReference ref : refs)
                        inputs.add(Map.of("type", "image_url", "image_url", Map.of("url", ref.value())));
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("model", request.model().id());
                    body.put("prompt", request.prompt());
                    body.put("input_references", inputs.isEmpty() ? null : inputs);
                    return MediaProtocol.json(Options.mergeJsonRecords(body, fields));
                });
            }
            // Owned bytes go through multipart edits; remote URLs, file IDs and `json-edits` hosts use the JSON body.
            if (options.imageInput() == OpenAIImageInput.EDITS && !images.isEmpty()
                    && images.stream().allMatch(OpenAIImages::isInline)
                    && (mask == null || isInline(mask))) {
                return uploadForm(request, images, mask, fields);
            }
            return Effect.forEach(images, image -> reference(image, request.model().provider()))
                    .flatMap(refs -> (mask == null ? Effect.<Map<String, Object>, AIError>succeed(null)
                            : reference(mask, request.model().provider()))
                            .map(maskRef -> {
                                Map<String, Object> body = new LinkedHashMap<>();
                                body.put("model", request.model().id());
                                body.put("prompt", request.prompt());
                                body.put("images", refs.isEmpty() ? null : refs);
                                body.put("mask", maskRef);
                                return MediaProtocol.json(Options.mergeJsonRecords(body, fields));
                            }));
        });
    }

    private static Map<String, Object> httpBody(ImageRequest request) {
        return request.http() == null || request.http().http() == null ? null : request.http().http().body();
    }

    /** The multipart edit: owned bytes for each image, and the mask when given. */
    static Effect<MediaProtocol.Body, AIError> uploadForm(ImageRequest request, List<Media.Asset> images, Media.Asset mask,
            Map<String, Object> fields) {
        Map<String, Object> text = new LinkedHashMap<>();
        text.put("model", request.model().id());
        text.put("prompt", request.prompt());
        return Effect.forEach(images, image -> MediaInput.inlineBytes(ROUTE.id(), image)).flatMap(uploads -> {
            Effect<byte[], AIError> maskBytes = mask == null ? Effect.succeed(null)
                    : MediaInput.inlineBytes(ROUTE.id(), mask);
            return maskBytes.map(maskData -> {
                MediaInput.Form form = new MediaInput.Form();
                MediaInput.appendFields(form, text, fields, RESERVED_FORM_FIELDS, null);
                for (int index = 0; index < uploads.size(); index++) {
                    form.appendBlob("image[]", MediaInput.blob(uploads.get(index), images.get(index).mediaType()),
                            "image-" + index);
                }
                if (mask != null) form.appendBlob("mask", MediaInput.blob(maskData, mask.mediaType()), "mask");
                return MediaProtocol.multipart(form);
            });
        });
    }

    /** {@code usage}: a native usage object with a count; a usage object without any count is no usage. */
    static Usage usage(JsonNode value, String provider) {
        if (value == null || value.isNull()) return null;
        if (value.get("input_tokens") == null && value.get("output_tokens") == null && value.get("total_tokens") == null)
            return null;
        JsonNode input = value.get("input_tokens_details");
        JsonNode output = value.get("output_tokens_details");
        return MediaUsage.of(
                MediaUsage.dbl(intOf(value.get("input_tokens"))),
                MediaUsage.dbl(intOf(value.get("output_tokens"))),
                MediaUsage.dbl(intOf(value.get("total_tokens"))),
                MediaUsage.imageFlow(intOf(input == null ? null : input.get("image_tokens")),
                        intOf(output == null ? null : output.get("image_tokens"))),
                null, null, Map.of(provider, MAPPER.convertValue(value, Map.class)));
    }

    private static Integer intOf(JsonNode node) {
        return node != null && node.isNumber() ? node.asInt() : null;
    }

    /** {@code info}: a {@code WIDTHxHEIGHT} size gives dimensions; {@code auto} or any other value leaves them unknown. */
    static Media.Info info(String format, String size) {
        Matcher match = size == null ? null : Pattern.compile("^(\\d+)x(\\d+)$").matcher(size);
        if (match != null && match.matches()) {
            return new Media.Info(Double.parseDouble(match.group(1)), Double.parseDouble(match.group(2)), null, null,
                    null, null, format);
        }
        return new Media.Info(null, null, null, null, null, null, format);
    }

    static String text(JsonNode node) {
        return node == null || node.isNull() ? null : node.asText();
    }

    /** One stream event, or null for an event type this protocol does not read. */
    static JsonNode decodeEvent(String frame) {
        JsonNode event;
        try {
            event = MAPPER.readTree(frame);
        } catch (Exception cause) {
            throw new IllegalStateException(ROUTE.name() + " sent an invalid stream event", cause);
        }
        JsonNode type = event == null ? null : event.get("type");
        if (type == null || !type.isTextual()) throw new IllegalStateException(ROUTE.name() + " sent an invalid stream event");
        return EVENT_TYPES.contains(type.asText()) ? event : null;
    }

    static Effect<MediaProtocol.Step<State, ImageEvent>, AIError> onEvent(State state, String frame) {
        JsonNode event;
        try {
            event = decodeEvent(frame);
        } catch (IllegalStateException cause) {
            return Effect.fail(ROUTE.frameError(cause.getMessage(), frame, cause.getCause()));
        }
        if (event == null) return Effect.succeed(new MediaProtocol.Step<>(state, List.of()));
        String type = event.get("type").asText();
        if ("error".equals(type)) {
            JsonNode error = event.get("error");
            String message = error != null && text(error.get("message")) != null ? text(error.get("message"))
                    : "unknown error";
            return Effect.fail(new AIError(ProviderError.classifyProviderFailure(
                    new ProviderError.ProviderFailure(ROUTE.name() + " stream failed: " + message).rawBody(frame))));
        }
        String format = text(event.get("output_format"));
        String size = text(event.get("size"));
        if (event.has("partial_image_index")) {
            return eventImage(frame, ROUTE.name() + " partial image", text(event.get("b64_json")), format, size)
                    .map(image -> new MediaProtocol.Step<>(state, List.of(new Image.ImagePartial(
                            event.get("partial_image_index").asInt(), image))));
        }
        return eventImage(frame, ROUTE.name() + " result " + state.completed(), text(event.get("b64_json")), format, size)
                .map(image -> new MediaProtocol.Step<>(
                        new State(state.completed() + 1, format, size, text(event.get("quality")),
                                text(event.get("background")), event.get("usage")),
                        List.of(new Image.ImageOutput(state.completed(), image))));
    }

    static Effect<Media.Asset, AIError> eventImage(String frame, String label, String data, String format, String size) {
        return MediaInput.decodedAsset((message, cause) -> ROUTE.frameError(message, frame, cause), label, data,
                "image/" + format, new Media.AssetOptions(info(format, size), null, null, null));
    }

    /** A non-streamed document: every image of its {@code data} array, the rendered settings, and the usage. */
    static Effect<MediaProtocol.Step<State, ImageEvent>, AIError> onDocument(Document frame) {
        MediaInput.Invalid invalid = (message, cause) -> ROUTE.frameError(message, frame.document(), cause);
        JsonNode decoded;
        try {
            decoded = MAPPER.readTree(frame.document());
        } catch (Exception cause) {
            return Effect.fail(invalid.apply(ROUTE.name() + " returned an invalid response", cause));
        }
        JsonNode data = decoded == null ? null : decoded.get("data");
        if (data == null || !data.isArray()) return Effect.fail(invalid.apply(ROUTE.name() + " returned an invalid response", null));
        // Compatible hosts may omit `output_format` and ignore the requested one, so the bytes decide unreported types.
        String format = text(decoded.get("output_format"));
        String mediaType = format == null ? null : "image/" + format;
        String size = text(decoded.get("size"));
        List<JsonNode> items = new ArrayList<>();
        for (JsonNode item : data) items.add(item);
        List<Integer> positions = new ArrayList<>();
        for (int index = 0; index < items.size(); index++) positions.add(index);
        return Effect.forEach(positions, index -> MediaInput.imageOutput(invalid, ROUTE.name() + " result " + index,
                new MediaInput.ImageItem(text(items.get(index).get("b64_json")), text(items.get(index).get("url"))),
                mediaType, new Media.AssetOptions(info(format, size), null, null, null))).flatMap(images -> {
            if (images.isEmpty()) return Effect.fail(invalid.apply(ROUTE.name() + " returned no images", null));
            State state = new State(images.size(), format, size, text(decoded.get("quality")),
                    text(decoded.get("background")), decoded.get("usage"));
            List<ImageEvent> events = new ArrayList<>();
            for (int index = 0; index < images.size(); index++) events.add(new Image.ImageOutput(index, images.get(index)));
            return Effect.succeed(new MediaProtocol.Step<>(state, events));
        });
    }

    static Effect<MediaProtocol.Step<State, ImageEvent>, AIError> step(State state, Object frame) {
        return frame instanceof String text ? onEvent(state, text) : onDocument((Document) frame);
    }

    /** {@code finish}: the usage and the rendered settings; fails when no image completed. */
    static Effect<List<ImageEvent>, AIError> finish(State state, MediaProtocol.ResponseContext<ImageRequest> context) {
        if (state.completed() == 0) return Effect.fail(ROUTE.incomplete());
        String provider = context.context().request().model().provider();
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("outputFormat", state.format());
        settings.put("size", state.size());
        settings.put("quality", state.quality());
        settings.put("background", state.background());
        Map<String, Object> nativeMap = new LinkedHashMap<>();
        nativeMap.put(provider, settings);
        return Effect.succeed(List.of(new Image.ImageFinish(usage(state.usage(), provider), nativeMap)));
    }

    /** The protocol for one input mode: streamed SSE for {@code stream} requests, the whole document otherwise. */
    static MediaProtocol.Streamed<ImageRequest, ImageEvent, Object, State> makeProtocol(Variant options) {
        return MediaProtocol.stream(ROUTE, List.of(),
                addressed -> fromRequest(addressed, options),
                (bytes, context) -> context.request().mode() == MediaProtocol.Mode.STREAM
                        ? Framing.sse.frame().apply(bytes).map(frame -> (Object) frame)
                        : Framing.document.frame().apply(bytes).map(doc -> (Object) new Document(doc)),
                () -> new State(0, null, null, null, null, null),
                OpenAIImages::step,
                OpenAIImages::finish);
    }

    public static final MediaProtocol.Streamed<ImageRequest, ImageEvent, Object, State> protocol =
            makeProtocol(new Variant(pixelSize, OpenAIImageInput.EDITS));

    /** The API any host of this format binds with its own base URL and auth. */
    public static final Api.Media api = Api.http(new Api.MediaInput("openai-images", "image", protocol,
            (Function<ImageRequest, String>) request -> isEdit(request) ? EDIT_PATH : PATH, null));

    /**
     * OpenAI Images as a host that differs from OpenAI serves it: {@code sizing} replaces the {@code size} that
     * {@code aspect} and {@code resolution} lower to, and {@code imageInput} how input images are sent.
     */
    public static Api.Media variant(OpenAIImageSizing sizing, OpenAIImageInput imageInput) {
        OpenAIImageInput input = imageInput == null ? OpenAIImageInput.EDITS : imageInput;
        OpenAIImageSizing chosen = sizing == null ? pixelSize : sizing;
        return Api.http(new Api.MediaInput("openai-images", "image", makeProtocol(new Variant(chosen, input)),
                (Function<ImageRequest, String>) request -> input != OpenAIImageInput.REFERENCES && isEdit(request)
                        ? EDIT_PATH : PATH, null));
    }
}
