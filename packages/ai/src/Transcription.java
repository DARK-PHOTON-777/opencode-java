package opencode.ai;

// Port of ai/src/transcription.ts. Upstream `export const Transcription = {...}` is the class's static members.
// Requirements (`AIService`) are provided through the fiber context via `AIService.TAG.use`; Effects here carry only A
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
import opencode.ai.schema.Errors.InvalidProviderOutputError;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Options;

public final class Transcription {
    private Transcription() {}

    /** A model on a transcription API: the plain {@code Model} record of kind {@code transcription}. */
    public static final Schema<Object> TranscriptionModelSchema =
            Schema.declare(value -> Model.isModel(value, "transcription"), "Transcription.Model");

    /** Routes report the granularity they produced: {@code none}, {@code segment} or {@code word}. */
    public static final Schema<Object> TranscriptionTimestamps = Schema.literals(List.of("none", "segment", "word"));

    /**
     * A normalized transcription request (upstream {@code TranscriptionRequest}). Routes that cannot produce the requested
     * granularity fail typed; routes may return more than asked.
     */
    public record TranscriptionRequest(Model model, Media.Asset audio, String language, String prompt,
            String timestamps, Boolean diarize, Integer speakers, Map<String, Object> native_,
            Options.TransportOptions http, Object apiKey) implements MediaClient.ModelRequest<TranscriptionRequest> {

        /** A copy with the merged transport and native options (MediaRequest.withOverlay). */
        public TranscriptionRequest withOverlay(Options.TransportOptions transport, Map<String, Object> nativeOptions) {
            return new TranscriptionRequest(model, audio, language, prompt, timestamps, diarize, speakers,
                    nativeOptions, transport, apiKey);
        }

        /** A copy carrying {@code next} as its model (MediaRequest.withModel). */
        public TranscriptionRequest withModel(Model next) {
            return new TranscriptionRequest(next, audio, language, prompt, timestamps, diarize, speakers, native_,
                    http, apiKey);
        }
    }

    /**
     * Input accepted by {@code Transcription.request} and the calls. {@code audio} is an asset or plain data with a
     * detectable type: bytes, an {@code ArrayBuffer}, a {@code URL}, or a data, http(s) or base64 string.
     */
    public record TranscriptionRequestInput(Model model, Object audio, String language, String prompt,
            String timestamps, Boolean diarize, Integer speakers, Map<String, Object> native_,
            Options.TransportOptions http, Object apiKey) {}

    /** Speaker labels are provider-native (`A`, `0`, `spk:0`, `speaker_0`, or a known speaker name). */
    public record TranscriptionSegment(String text, double startSeconds, double endSeconds, String speaker) {}

    public record TranscriptionWord(String text, double startSeconds, double endSeconds, String speaker,
            Double confidence) {}

    /**
     * The response of a finished transcription (upstream {@code TranscriptionResponse}). {@code language} is
     * provider-native as detected or echoed (`en`, `english`, `en_us`), lowercased but not normalized.
     */
    public record TranscriptionResponse(String text, List<TranscriptionSegment> segments, List<TranscriptionWord> words,
            String language, Double durationSeconds, Usage usage, Map<String, Map<String, Object>> native_) {}

    /** A transcription event, tagged by {@code type}. */
    public sealed interface TranscriptionEvent
            permits TranscriptionProgress, TranscriptionTextDelta, TranscriptionSegmentEvent, TranscriptionFinish {
        String type();
    }

    /** Progress of a running job (the shared {@code generation-progress} event). */
    public record TranscriptionProgress(Observation event) implements TranscriptionEvent {
        @Override
        public String type() {
            return event.type();
        }
    }

    /** Transcript text since the previous delta, like text streaming's {@code TextDelta}. */
    public record TranscriptionTextDelta(String text) implements TranscriptionEvent {
        @Override
        public String type() {
            return "text-delta";
        }
    }

    public record TranscriptionSegmentEvent(TranscriptionSegment segment) implements TranscriptionEvent {
        @Override
        public String type() {
            return "segment";
        }
    }

    public record TranscriptionFinish(String text, List<TranscriptionSegment> segments, List<TranscriptionWord> words,
            String language, Double durationSeconds, Usage usage, Map<String, Map<String, Object>> native_)
            implements TranscriptionEvent {
        @Override
        public String type() {
            return "finish";
        }
    }

    /** Folds a finished transcription stream into its response (upstream {@code collectTranscriptionResponse}). */
    public static Effect<TranscriptionResponse, AIError> collectTranscriptionResponse(List<TranscriptionEvent> events) {
        for (TranscriptionEvent event : events) {
            if (event instanceof TranscriptionFinish f) {
                return Effect.succeed(new TranscriptionResponse(f.text(), f.segments(), f.words(), f.language(),
                        f.durationSeconds(), f.usage(), f.native_()));
            }
        }
        return Effect.fail(new AIError(new InvalidProviderOutputError(
                "The transcription stream completed without a finish event", null, null, null,
                "incomplete-stream", null)));
    }

    public static final Schema<Rec> TranscriptionRequestSchema = Schema.struct(
            "model", TranscriptionModelSchema,
            "audio", Embedding.ASSET,
            "language", Schema.optional(Schema.string()),
            "prompt", Schema.optional(Schema.string()),
            "timestamps", Schema.optional(TranscriptionTimestamps),
            "diarize", Schema.optional(Schema.bool()),
            "speakers", Schema.optional(Schema.integer()),
            "native", Schema.optional(Options.NativeOptionsSchema));

    /** Normalize transcription request input into a plain {@code TranscriptionRequest} (upstream {@code request}). */
    public static TranscriptionRequest request(TranscriptionRequestInput input) {
        return new TranscriptionRequest(input.model(), Media.make(input.audio(), null), input.language(), input.prompt(),
                input.timestamps(), input.diarize(), input.speakers(), input.native_(), input.http(), input.apiKey());
    }

    /** Decodes a request struct (upstream {@code requestParser(TranscriptionRequestSchema)}) into the typed request. */
    @SuppressWarnings("unchecked")
    static TranscriptionRequest decodeRequest(Object value) {
        Rec r = Schema.decodeUnknownSync(TranscriptionRequestSchema, value);
        return new TranscriptionRequest((Model) r.get("model"), (Media.Asset) r.get("audio"), (String) r.get("language"),
                (String) r.get("prompt"), (String) r.get("timestamps"), (Boolean) r.get("diarize"),
                (Integer) r.get("speakers"), (Map<String, Object>) r.get("native"), null, null);
    }

    private static Effect<TranscriptionRequest, AIError> requestEffect(TranscriptionRequestInput input) {
        return MediaModel.requestParser(Transcription::decodeRequest).apply(() -> request(input));
    }

    /** Submit a transcription, wait for it, and return the response (upstream {@code generate}). */
    public static Effect<TranscriptionResponse, AIError> generate(TranscriptionRequestInput input, AwaitOptions options) {
        return requestEffect(input).flatMap(request ->
                AIService.TAG.use(ai -> ai.transcription().generate(request, options)));
    }

    /** Submit a transcription and stream its events (upstream {@code stream}). */
    public static Stream<TranscriptionEvent, AIError> stream(TranscriptionRequestInput input, AwaitOptions options) {
        // MediaClient.Interface.stream is typed Stream<Object, AIError>; its events are TranscriptionEvent.
        return Stream.unwrap(requestEffect(input).flatMap(request ->
                AIService.TAG.use(ai -> Effect.succeed(castStream(ai.transcription().stream(request, options))))));
    }

    @SuppressWarnings("unchecked")
    private static Stream<TranscriptionEvent, AIError> castStream(Stream<?, ?> events) {
        return (Stream<TranscriptionEvent, AIError>) events;
    }

    /** Submit a transcription and return at once; nothing polls (upstream {@code start}). */
    public static Effect<Job, AIError> start(TranscriptionRequestInput input) {
        return requestEffect(input).flatMap(request -> AIService.TAG.use(ai -> ai.transcription().start(request)));
    }

    /** One status read for a job ID (upstream {@code status}). */
    public static Effect<Status, AIError> status(Model model, String id, JobOptions options) {
        return AIService.TAG.use(ai -> ai.transcription().status(model, id, options));
    }

    /** The finished result; fails while the job is still running (upstream {@code result}). */
    public static Effect<TranscriptionResponse, AIError> result(Model model, String id, JobOptions options) {
        return AIService.TAG.use(ai -> ai.transcription().result(model, id, options));
    }

    /** Ask the provider to stop the job; fails with {@code UnsupportedOperation} without a cancel call (upstream {@code cancel}). */
    public static Effect<Void, AIError> cancel(Model model, String id, JobOptions options) {
        return AIService.TAG.use(ai -> ai.transcription().cancel(model, id, options));
    }
}
