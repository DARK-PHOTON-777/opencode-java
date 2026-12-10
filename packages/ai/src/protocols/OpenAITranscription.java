package opencode.ai.protocols;

// Port of ai/src/protocols/openai-transcription.ts (`export const OpenAITranscription = { protocol, api }`).
//
// OpenAI's transcription endpoint: a multipart upload, optionally streamed as SSE text deltas and segments. whisper-1
// ignores `stream`, so its stream mode sends a plain request and emits only the finish event. Frames are read through
// Jackson; the field rules the TS Schema structs enforce are checked by hand here.

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Effect;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import opencode.ai.Api;
import opencode.ai.Media;
import opencode.ai.route.Media.Addressed;
import opencode.ai.Transcription;
import opencode.ai.Transcription.TranscriptionEvent;
import opencode.ai.Transcription.TranscriptionSegment;
import opencode.ai.Transcription.TranscriptionWord;
import opencode.ai.protocols.utils.MediaInput;
import opencode.ai.protocols.utils.MediaUsage;
import opencode.ai.route.Framing;
import opencode.ai.route.MediaProtocol;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Options;
import opencode.ai.ProviderError;
import opencode.ai.utils.MediaType;

public final class OpenAITranscription {
    private OpenAITranscription() {}

    public static final String DEFAULT_BASE_URL = "https://api.openai.com/v1";
    public static final String PATH = "/audio/transcriptions";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    static final MediaProtocol.Identity ROUTE =
            MediaProtocol.identity("openai-transcription", "OpenAI Transcription", "openai");

    private static final Set<String> EVENT_TYPES =
            Set.of("transcript.text.delta", "transcript.text.segment", "transcript.text.done", "error");

    /** Multipart field names the route owns; {@code http.body} overlays cannot replace them. */
    static final Set<String> RESERVED_FORM_FIELDS = Set.of(
            "file", "model", "prompt", "language", "response_format", "timestamp_granularities", "stream");

    /** What a model accepts; {@code languageField} is {@code language}, or {@code languages[]} for gpt-transcribe. */
    record Capabilities(boolean stream, List<String> timestamps, boolean diarize, String languageField) {}

    static final Capabilities TRANSCRIBE = new Capabilities(true, List.of(), false, "language");

    static Capabilities capabilities(String model) {
        if (model.startsWith("whisper")) return new Capabilities(false, List.of("segment", "word"), false, "language");
        if (model.contains("diarize")) return new Capabilities(true, List.of("segment"), true, "language");
        // `gpt-transcribe` replaces `language` with `languages[]` and rejects both together.
        if (model.startsWith("gpt-transcribe")) return new Capabilities(true, List.of(), false, "languages");
        return TRANSCRIBE;
    }

    /** Whether the request is streamed as events (whisper-1 ignores {@code stream}). */
    static boolean streamsEvents(Addressed<Transcription.TranscriptionRequest> request) {
        return request.mode() == MediaProtocol.Mode.STREAM && capabilities(request.model().id()).stream();
    }

    static Effect<Void, AIError> validate(Addressed<Transcription.TranscriptionRequest> addressed, Capabilities model) {
        Transcription.TranscriptionRequest request = addressed.base();
        String id = request.model().id();
        if (Boolean.TRUE.equals(request.diarize()) && !model.diarize())
            return Effect.fail(ROUTE.unsupported("media.diarize", id + " does not diarize; use gpt-4o-transcribe-diarize"));
        if (request.prompt() != null && model.diarize())
            return Effect.fail(ROUTE.unsupported("media.prompt", id + " does not accept a prompt"));
        if (request.timestamps() == null || "none".equals(request.timestamps())
                || model.timestamps().contains(request.timestamps()))
            return Effect.succeed(null);
        return Effect.fail(ROUTE.unsupported("media.timestamps",
                id + " does not return " + request.timestamps() + " timestamps"));
    }

    /** {@code fromRequest}: a multipart upload named by its media type's extension. */
    static Effect<MediaProtocol.Body, AIError> fromRequest(Addressed<Transcription.TranscriptionRequest> addressed) {
        Transcription.TranscriptionRequest request = addressed.base();
        Capabilities model = capabilities(request.model().id());
        Effect<Void, AIError> valid = validate(addressed, model);
        Effect<MediaProtocol.Body, AIError> rest = Effect.suspend(() -> {
            // The API detects the audio format from the upload's filename extension.
            String extension = MediaType.mediaTypeExtension(request.audio().mediaType());
            if (extension == null)
                return Effect.fail(Shared.invalidRequest(ROUTE.name() + " cannot name a "
                        + request.audio().mediaType() + " upload; send mp3, mp4, m4a, wav, webm, ogg, or flac audio"));
            String responseFormat = model.diarize() ? "diarized_json"
                    : request.timestamps() == null || "none".equals(request.timestamps()) ? null : "verbose_json";
            return MediaInput.inlineBytes(ROUTE.id(), request.audio()).map(audio -> {
                MediaInput.Form form = new MediaInput.Form();
                form.appendBlob("file", MediaInput.blob(audio, request.audio().mediaType()), "audio." + extension);
                Map<String, Object> fields = new java.util.LinkedHashMap<>();
                fields.put("model", request.model().id());
                if ("language".equals(model.languageField())) put(fields, "language", request.language());
                if ("languages".equals(model.languageField()) && request.language() != null)
                    fields.put("languages", List.of(request.language()));
                put(fields, "prompt", request.prompt());
                put(fields, "response_format", responseFormat);
                if ("verbose_json".equals(responseFormat)) fields.put("timestamp_granularities", List.of(request.timestamps()));
                // Diarizing audio longer than 30 seconds requires a chunking strategy.
                if (model.diarize()) fields.put("chunking_strategy", "auto");
                if (streamsEvents(addressed)) fields.put("stream", true);
                Map<String, Object> overlay = Options.mergeJsonRecords(request.native_(),
                        request.http() == null || request.http().http() == null ? null : request.http().http().body());
                MediaInput.appendFields(form, fields, overlay, RESERVED_FORM_FIELDS, "key[]");
                return MediaProtocol.multipart(form);
            });
        });
        return valid.flatMap(ignored -> rest);
    }

    private static void put(Map<String, Object> fields, String key, Object value) {
        if (value != null) fields.put(key, value);
    }

    /** A transcript's segment: its text is trimmed. */
    static TranscriptionSegment segment(JsonNode value) {
        return new TranscriptionSegment(value.get("text").asText().trim(), value.get("start").asDouble(),
                value.get("end").asDouble(), text(value.get("speaker")));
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

    /** A document (non-streamed) response: the transcript object, decoded when the frame arrives. */
    public record Document(String document) {}

    /** Parser state: the segments streamed so far and the transcript, once it arrived. */
    public record State(List<TranscriptionSegment> segments, JsonNode transcript) {}

    static Effect<MediaProtocol.Step<State, TranscriptionEvent>, AIError> onEvent(State state, String frame) {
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
            String message = text(event.get("message")) != null ? text(event.get("message"))
                    : error != null && error.get("message") != null ? text(error.get("message")) : "unknown error";
            return Effect.fail(new AIError(ProviderError.classifyProviderFailure(
                    new ProviderError.ProviderFailure(ROUTE.name() + " stream failed: " + message).rawBody(frame))));
        }
        if ("transcript.text.done".equals(type))
            return Effect.succeed(new MediaProtocol.Step<>(new State(state.segments(), event), List.of()));
        if ("transcript.text.delta".equals(type)) {
            String delta = event.get("delta").asText();
            return Effect.succeed(new MediaProtocol.Step<>(state, delta.isEmpty() ? List.of()
                    : List.of(new Transcription.TranscriptionTextDelta(delta))));
        }
        TranscriptionSegment next = segment(event);
        List<TranscriptionSegment> segments = new ArrayList<>(state.segments());
        segments.add(next);
        return Effect.succeed(new MediaProtocol.Step<>(new State(segments, state.transcript()),
                List.of(new Transcription.TranscriptionSegmentEvent(next))));
    }

    /** The document frame: the transcript object becomes the state's transcript. */
    static Effect<MediaProtocol.Step<State, TranscriptionEvent>, AIError> onDocument(State state, Document frame) {
        JsonNode transcript;
        try {
            transcript = MAPPER.readTree(frame.document());
        } catch (Exception cause) {
            return Effect.fail(ROUTE.frameError(ROUTE.name() + " sent an invalid stream event", frame.document(), cause));
        }
        if (transcript == null || text(transcript.get("text")) == null)
            return Effect.fail(ROUTE.frameError(ROUTE.name() + " sent an invalid stream event", frame.document(), null));
        return Effect.succeed(new MediaProtocol.Step<>(new State(state.segments(), transcript), List.of()));
    }

    static Effect<MediaProtocol.Step<State, TranscriptionEvent>, AIError> step(State state, Object frame) {
        return frame instanceof String text ? onEvent(state, text) : onDocument(state, (Document) frame);
    }

    /** {@code usage}: a token count or a duration. */
    static Usage usage(JsonNode value) {
        if (value == null || value.isNull()) return null;
        Map<String, Map<String, Object>> nativeMap = Map.of("openai", MAPPER.convertValue(value, Map.class));
        if ("duration".equals(text(value.get("type"))))
            return MediaUsage.of(null, null, null, null, MediaUsage.audioSeconds(value.get("seconds").asDouble()), null,
                    nativeMap);
        JsonNode details = value.get("input_token_details");
        Integer audioTokens = details == null || details.get("audio_tokens") == null ? null
                : details.get("audio_tokens").asInt();
        return MediaUsage.of(MediaUsage.dbl(intOrNull(value.get("input_tokens"))),
                MediaUsage.dbl(intOrNull(value.get("output_tokens"))),
                MediaUsage.dbl(intOrNull(value.get("total_tokens"))), null,
                MediaUsage.audioFlow(audioTokens, null), null, nativeMap);
    }

    private static Integer intOrNull(JsonNode node) {
        return node == null || node.isNull() ? null : node.asInt();
    }

    /** {@code finish}: the transcript's text, segments, words, language and usage; fails without a transcript. */
    static Effect<List<TranscriptionEvent>, AIError> finish(State state) {
        JsonNode transcript = state.transcript();
        if (transcript == null) return Effect.fail(ROUTE.incomplete());
        List<TranscriptionSegment> segments = new ArrayList<>();
        if (transcript.get("segments") != null) {
            for (JsonNode item : transcript.get("segments")) segments.add(segment(item));
        } else {
            segments.addAll(state.segments());
        }
        List<TranscriptionWord> words = null;
        if (transcript.get("words") != null) {
            words = new ArrayList<>();
            for (JsonNode word : transcript.get("words")) {
                words.add(new TranscriptionWord(word.get("word").asText(), word.get("start").asDouble(),
                        word.get("end").asDouble(), null, null));
            }
        }
        String language = text(transcript.get("language"));
        if (language == null && transcript.get("languages") != null && transcript.get("languages").size() > 0)
            language = text(transcript.get("languages").get(0).get("code"));
        JsonNode duration = transcript.get("duration");
        return Effect.succeed(List.of(new Transcription.TranscriptionFinish(
                transcript.get("text").asText(),
                segments.isEmpty() ? null : segments,
                words,
                language == null ? null : language.toLowerCase(Locale.ROOT),
                duration == null ? null : duration.asDouble(),
                usage(transcript.get("usage")),
                null)));
    }

    /** The protocol: a streamed media protocol; {@code stream} sends SSE frames, otherwise the whole document. */
    public static final MediaProtocol.Streamed<Transcription.TranscriptionRequest, TranscriptionEvent, Object, State> protocol =
            MediaProtocol.stream(ROUTE, List.of("speakers"),
                    OpenAITranscription::fromRequest,
                    (bytes, context) -> streamsEvents(context.request())
                            ? Framing.sse.frame().apply(bytes).map(frame -> (Object) frame)
                            : Framing.document.frame().apply(bytes).map(doc -> (Object) new Document(doc)),
                    () -> new State(new ArrayList<>(), null),
                    OpenAITranscription::step,
                    (state, context) -> finish(state));

    /** The API any host of this format binds with its own base URL and auth. */
    public static final Api.Media api = Api.http(new Api.MediaInput("openai-transcription", "transcription", protocol,
            PATH, null));
}
