package opencode.ai;

// Port of ai/src/video.ts. Upstream `export const Video = {...}` is the class's static members.
// Requirements (`AI.Service`) are provided through the fiber context via `AIService.TAG.use`; Effects here carry only A
// and E. Follows the sibling Image.java conventions.

import effect4j.Effect;
import effect4j.Schema;
import effect4j.Stream;
import effect4j.schema.Rec;
import effect4j.schema.Check;
import java.util.List;
import java.util.Map;
import opencode.ai.Generation.AwaitOptions;
import opencode.ai.Generation.Job;
import opencode.ai.Generation.JobOptions;
import opencode.ai.Generation.Observation;
import opencode.ai.Generation.Status;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Options;

public final class Video {
    private Video() {}

    /** A model on a video API: the plain {@code Model} record of kind {@code video}. */
    public static final Schema<Object> VideoModelSchema = Schema.declare(value -> Model.isModel(value, "video"), "Video.Model");

    /** Output aspect: a {@code width:height} ratio (Media.AspectRatio), or the literal {@code auto}. */
    public static final Schema<Object> VideoAspectRatio = Schema.union(Schema.string(), Schema.literal("auto"));

    /** A normalized video request (upstream {@code VideoRequest}); {@code resolution} is an open string. */
    public record VideoRequest(Model model, String prompt, Media.Asset start, Media.Asset end,
            List<Media.Asset> references, Double duration, Object aspect, String resolution, Boolean sound,
            Map<String, Object> native_, Options.TransportOptions http, Object apiKey)
            implements MediaClient.ModelRequest<VideoRequest> {

        /** A copy with the merged transport and native options (MediaRequest.withOverlay). */
        public VideoRequest withOverlay(Options.TransportOptions transport, Map<String, Object> nativeOptions) {
            return new VideoRequest(model, prompt, start, end, references, duration, aspect, resolution, sound,
                    nativeOptions, transport, apiKey);
        }

        /** A copy carrying {@code next} as its model (MediaRequest.withModel). */
        public VideoRequest withModel(Model next) {
            return new VideoRequest(next, prompt, start, end, references, duration, aspect, resolution, sound,
                    native_, http, apiKey);
        }
    }

    /**
     * Input accepted by {@code ai.video.request}, {@code generate}, {@code stream} and {@code start}. {@code start} and
     * {@code end} are images (a {@code Media.image(...)}, or a URL, data URL, base64 string or bytes); {@code references}
     * are any media input.
     */
    public record VideoRequestInput(Model model, String prompt, Object start, Object end, List<Object> references,
            Double duration, Object aspect, String resolution, Boolean sound, Map<String, Object> native_,
            Options.TransportOptions http, Object apiKey) {}

    /** The response of a finished video call (upstream {@code VideoResponse}). */
    public record VideoResponse(List<Media.Asset> videos, Usage usage, Map<String, Map<String, Object>> native_) {}

    /** A video event, tagged by {@code type}: progress, a finished video or the finish marker. */
    public sealed interface VideoEvent permits VideoProgress, VideoOutput, VideoFinish {
        String type();
    }

    /** Progress of a running generation (the shared {@code generation-progress} event). */
    public record VideoProgress(Observation event) implements VideoEvent {
        @Override
        public String type() {
            return event.type();
        }
    }

    public record VideoOutput(int index, Media.Asset video) implements VideoEvent {
        @Override
        public String type() {
            return "video";
        }
    }

    public record VideoFinish(Usage usage, Map<String, Map<String, Object>> native_) implements VideoEvent {
        @Override
        public String type() {
            return "finish";
        }
    }

    public static final Schema<Rec> VideoRequestSchema = Schema.struct(
            "model", VideoModelSchema,
            "prompt", Schema.string(),
            "start", Schema.optional(Embedding.ASSET),
            "end", Schema.optional(Embedding.ASSET),
            "references", Schema.optional(Schema.array(Embedding.ASSET)),
            "duration", Schema.optional(Schema.finite().check(Check.isGreaterThan(0))),
            "aspect", Schema.optional(VideoAspectRatio),
            "resolution", Schema.optional(Schema.string()),
            "sound", Schema.optional(Schema.bool()),
            "native", Schema.optional(Options.NativeOptionsSchema));

    /** Normalize video request input into a plain {@code VideoRequest} (upstream {@code request}). */
    public static VideoRequest request(VideoRequestInput input) {
        return new VideoRequest(
                input.model(),
                input.prompt(),
                input.start() == null ? null : Media.image(input.start(), null),
                input.end() == null ? null : Media.image(input.end(), null),
                input.references() == null ? null : input.references().stream().map(r -> Media.make(r, null)).toList(),
                input.duration(),
                input.aspect(),
                input.resolution(),
                input.sound(),
                input.native_(),
                input.http(),
                input.apiKey());
    }

    /** Decodes a request struct (upstream {@code requestParser(VideoRequestSchema)}) into the typed request. */
    @SuppressWarnings("unchecked")
    static VideoRequest decodeRequest(Object value) {
        Rec r = Schema.decodeUnknownSync(VideoRequestSchema, value);
        return new VideoRequest((Model) r.get("model"), (String) r.get("prompt"), (Media.Asset) r.get("start"),
                (Media.Asset) r.get("end"), (List<Media.Asset>) r.get("references"), (Double) r.get("duration"),
                r.get("aspect"), (String) r.get("resolution"), (Boolean) r.get("sound"),
                (Map<String, Object>) r.get("native"), null, null);
    }

    private static Effect<VideoRequest, AIError> requestEffect(VideoRequestInput input) {
        return MediaModel.requestParser(Video::decodeRequest).apply(() -> request(input));
    }

    /** Submit a generation, poll it until it finishes, and return the videos (upstream {@code generate}). */
    public static Effect<VideoResponse, AIError> generate(VideoRequestInput input, AwaitOptions options) {
        return requestEffect(input).flatMap(request ->
                AIService.TAG.use(ai -> ai.video().generate(request, options)));
    }

    /** Submit a generation and stream its progress, then each video and {@code finish} (upstream {@code stream}). */
    public static Stream<VideoEvent, AIError> stream(VideoRequestInput input, AwaitOptions options) {
        // MediaClient.Interface.stream is typed Stream<Object, AIError>; its events are VideoEvent.
        return Stream.unwrap(requestEffect(input).flatMap(request ->
                AIService.TAG.use(ai -> Effect.succeed(castStream(ai.video().stream(request, options))))));
    }

    @SuppressWarnings("unchecked")
    private static Stream<VideoEvent, AIError> castStream(Stream<?, ?> events) {
        return (Stream<VideoEvent, AIError>) events;
    }

    /** Submit a generation and return at once; nothing polls (upstream {@code start}). */
    public static Effect<Job, AIError> start(VideoRequestInput input) {
        return requestEffect(input).flatMap(request -> AIService.TAG.use(ai -> ai.video().start(request)));
    }

    /** One status read for a job ID (upstream {@code status}). */
    public static Effect<Status, AIError> status(Model model, String id, JobOptions options) {
        return AIService.TAG.use(ai -> ai.video().status(model, id, options));
    }

    /** The finished result; fails while the job is still running (upstream {@code result}). */
    public static Effect<VideoResponse, AIError> result(Model model, String id, JobOptions options) {
        return AIService.TAG.use(ai -> ai.video().result(model, id, options));
    }

    /** Ask the provider to stop the job; fails with {@code UnsupportedOperation} without a cancel call (upstream {@code cancel}). */
    public static Effect<Void, AIError> cancel(Model model, String id, JobOptions options) {
        return AIService.TAG.use(ai -> ai.video().cancel(model, id, options));
    }
}
