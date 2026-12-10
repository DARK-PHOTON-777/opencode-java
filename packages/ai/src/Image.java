package opencode.ai;

import effect4j.Effect;
import effect4j.Schema;
import effect4j.Stream;
import effect4j.schema.Rec;
import java.util.ArrayList;
import java.util.List;
import opencode.ai.Generation.AwaitOptions;
import opencode.ai.Generation.Job;
import opencode.ai.Generation.JobOptions;
import opencode.ai.Generation.Observation;
import opencode.ai.Generation.Status;
import java.util.Map;
import opencode.ai.MediaClient.ModelRequest;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.InvalidProviderOutputError;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Options;

/**
 * Upstream {@code image.ts}: the model, request, job, response and events of an image call, plus the request-shaped call
 * API ({@code Image.generate}, {@code stream}, {@code start}, {@code status}, {@code result}, {@code cancel}).
 */
public final class Image {
    private Image() {}

    /** A model on an image API: the plain {@code Model} record of kind {@code image}. */
    public static final Schema<Object> ImageModelSchema =
            Schema.declare(value -> Model.isModel(value, "image"), "Image.Model");

    /** Aspect ratio of the output (upstream {@code ImageAspectRatio}, the {@code Media.AspectRatio} schema). */
    public static final Schema<String> ImageAspectRatio = Schema.string();

    /**
     * A normalized image request (upstream {@code ImageRequest}); {@code resolution} is a size tier, {@code 1K}, {@code 2K}
     * or {@code 4K} or an open string: {@code 1K} is about as many pixels as 1024x1024 at the requested aspect.
     */
    public record ImageRequest(Model model, String prompt, List<Media.Asset> images, Integer n, String aspect,
                               String resolution, Map<String, Object> native_,
                               Options.TransportOptions http, Object apiKey) implements ModelRequest<ImageRequest> {

        /** A copy with the merged transport and native options (MediaRequest.withOverlay). */
        public ImageRequest withOverlay(Options.TransportOptions transport, Map<String, Object> nativeOptions) {
            return new ImageRequest(model, prompt, images, n, aspect, resolution, nativeOptions, transport, apiKey);
        }

        /** A copy carrying {@code next} as its model (MediaRequest.withModel). */
        public ImageRequest withModel(Model next) {
            return new ImageRequest(next, prompt, images, n, aspect, resolution, native_, http, apiKey);
        }
    }

    /** Input accepted by {@code Image.request}, {@code generate}, {@code stream} and {@code start}. */
    public record ImageRequestInput(Model model, String prompt, List<Object> images, Integer n, String aspect,
                                    String resolution, Map<String, Object> native_,
                                    Options.TransportOptions http, Object apiKey) {}

    public static final Schema<Rec> ImageRequestSchema = Schema.struct(
            "model", ImageModelSchema,
            "prompt", Schema.string(),
            "images", Schema.optional(Schema.array(Embedding.ASSET)),
            "n", Schema.optional(Schema.integer()),
            "aspect", Schema.optional(ImageAspectRatio),
            "resolution", Schema.optional(Schema.string()),
            "native", Schema.optional(Options.NativeOptionsSchema));

    /** The response of a finished image call (upstream {@code ImageResponse}). */
    public record ImageResponse(List<Media.Asset> images, Usage usage, Map<String, Object> native_) {}

    /** The {@code index}-th lower-fidelity preview of an image still generating; the {@code image} event supersedes it. */
    public static final Schema<Rec> ImagePartialEvent = Schema.struct(
            "type", Schema.tag("image-partial"),
            "index", Schema.number(),
            "image", Embedding.ASSET);

    public static final Schema<Rec> ImageOutputEvent = Schema.struct(
            "type", Schema.tag("image"),
            "index", Schema.number(),
            "image", Embedding.ASSET);

    public static final Schema<Rec> ImageFinishEvent = Schema.struct(
            "type", Schema.tag("finish"),
            "usage", Schema.optional(Schema.unknown()),
            "native", Schema.optional(Options.NativeMetadataSchema));

    /** An image event, tagged by {@code type}: progress, a preview, a finished image or the finish marker. */
    public sealed interface ImageEvent permits ImageProgress, ImagePartial, ImageOutput, ImageFinish {
        String type();
    }

    /** Progress of a running generation (the shared {@code generation-progress} event). */
    public record ImageProgress(Observation event) implements ImageEvent {
        @Override
        public String type() {
            return event.type();
        }
    }

    public record ImagePartial(int index, Media.Asset image) implements ImageEvent {
        @Override
        public String type() {
            return "image-partial";
        }
    }

    public record ImageOutput(int index, Media.Asset image) implements ImageEvent {
        @Override
        public String type() {
            return "image";
        }
    }

    public record ImageFinish(Usage usage, Map<String, Object> native_) implements ImageEvent {
        @Override
        public String type() {
            return "finish";
        }
    }

    /** Folds a finished image stream into its response (upstream {@code collectImageResponse}). */
    public static Effect<ImageResponse, AIError> collectImageResponse(List<ImageEvent> events) {
        ImageFinish finish = null;
        for (ImageEvent event : events) {
            if (event instanceof ImageFinish f) {
                finish = f;
                break;
            }
        }
        if (finish == null) {
            return Effect.fail(new AIError(new InvalidProviderOutputError(
                    "The image stream completed without a finish event", null, null, null, "incomplete-stream", null)));
        }
        List<Media.Asset> images = new ArrayList<>();
        for (ImageEvent event : events) {
            if (event instanceof ImageOutput output) images.add(output.image());
        }
        return Effect.succeed(new ImageResponse(images, finish.usage(), finish.native_()));
    }

    /** Normalize image request input into a plain {@link ImageRequest}; images become assets. */
    public static ImageRequest request(ImageRequestInput input) {
        List<Media.Asset> images = null;
        if (input.images() != null) {
            images = new ArrayList<>(input.images().size());
            for (Object image : input.images()) images.add(Media.make(image, null));
        }
        return new ImageRequest(input.model(), input.prompt(), images, input.n(), input.aspect(), input.resolution(),
                input.native_(), input.http(), input.apiKey());
    }

    private static Effect<ImageRequest, AIError> requestEffect(ImageRequestInput input) {
        return MediaModel.<ImageRequest>requestParser(decoded -> (ImageRequest) decoded).apply(() -> request(input));
    }

    /** Submits, polls and returns the finished image response (upstream {@code generate}). */
    public static Effect<ImageResponse, AIError> generate(ImageRequestInput input, AwaitOptions options) {
        return requestEffect(input).flatMap(request ->
                AIService.TAG.use(ai -> ai.image().generate(request, options)));
    }

    /**
     * Gap: {@code MediaClient.Interface.stream} is declared as {@code Stream<Object, AIError>}; the events are
     * {@link ImageEvent}s by construction, so the cast only restores the element type.
     */
    @SuppressWarnings("unchecked")
    private static Stream<ImageEvent, AIError> imageStream(AIService.Interface ai, ImageRequest request,
            AwaitOptions options) {
        return (Stream<ImageEvent, AIError>) (Stream<?, AIError>) ai.image().stream(request, options);
    }

    /** Streams the image events of a request (upstream {@code stream}). */
    public static Stream<ImageEvent, AIError> stream(ImageRequestInput input, AwaitOptions options) {
        Effect<Stream<ImageEvent, AIError>, AIError> started = requestEffect(input).flatMap(request ->
                AIService.TAG.use(ai -> Effect.<Stream<ImageEvent, AIError>, AIError>succeed(imageStream(ai, request, options))));
        return Stream.unwrap(started);
    }

    /** Submit a generation and return at once; nothing polls (upstream {@code start}). */
    public static Effect<Job, AIError> start(ImageRequestInput input) {
        return requestEffect(input).flatMap(request -> AIService.TAG.use(ai -> ai.image().start(request)));
    }

    /** One status read for a job ID (upstream {@code status}). */
    public static Effect<Status, AIError> status(Model model, String id, JobOptions options) {
        return AIService.TAG.use(ai -> ai.image().status(model, id, options));
    }

    /** The finished result; fails while the job is still running, or with the provider's reason when it failed (upstream {@code result}). */
    public static Effect<ImageResponse, AIError> result(Model model, String id, JobOptions options) {
        return AIService.TAG.use(ai -> ai.image().result(model, id, options));
    }

    /** Ask the provider to stop the job; fails with UnsupportedOperation when the provider has no cancel call (upstream {@code cancel}). */
    public static Effect<Void, AIError> cancel(Model model, String id, JobOptions options) {
        return AIService.TAG.use(ai -> ai.image().cancel(model, id, options));
    }
}
