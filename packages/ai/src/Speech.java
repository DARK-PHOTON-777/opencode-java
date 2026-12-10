package opencode.ai;

import effect4j.Effect;
import effect4j.Stream;
import java.util.List;
import java.util.Map;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.InvalidProviderOutputError;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Options;

/**
 * Upstream {@code ai/src/speech.ts}: speech models, requests, responses and the {@code Speech} call API.
 *
 * {@code SpeechModel} is the sibling {@code opencode.ai.Model} record of kind {@code speech}. {@code SpeechVoice} is a
 * String or a {@code {id}} map. {@code SpeechFormat} is an open string. {@code SpeechEvent} is a non-sealed interface
 * because {@code ProgressEvent} (sibling {@code opencode.ai.Generation}) is a permitted member but lives in another
 * package. {@code Media.Asset} is the sibling media record.
 */
public final class Speech {
    private Speech() {}

    // Type aliases kept as Java types: SpeechOptions = Map<String, Object>; SpeechModelOptions<M> = the model's native options.

    /** Accepts a speech model: {@code isModel(value, "speech")}; upstream {@code SpeechModelSchema}. */
    public static boolean isSpeechModel(Object value) {
        return Model.isModel(value, "speech");
    }

    /** Provider-native: a name on OpenAI and Gemini, a voice id on ElevenLabs and Cartesia; {@code {id}} is an OpenAI custom voice. */
    /** A speech voice: a String name or id, or {@code Map.of("id", id)} for an OpenAI custom voice. */
    public static boolean isSpeechVoice(Object value) {
        return value instanceof String || (value instanceof Map<?, ?> m && m.get("id") instanceof String);
    }

    /** Granularity is provider-native: characters on ElevenLabs, words on Cartesia. */
    public record SpeechTimestamp(String text, Double startSeconds, Double endSeconds) {}

    /** A normalized speech request, the plain object {@code Speech.request(...)} returns. */
    public record SpeechRequest(
            Model model,
            String text,
            Object voice,
            String format,
            Double speed,
            String language,
            String instructions,
            Boolean timestamps,
            Map<String, Object> native_,
            Options.TransportOptions http,
            Object apiKey) implements MediaClient.ModelRequest<SpeechRequest> {

        /** A copy with the merged transport and native options (MediaRequest.withOverlay). */
        public SpeechRequest withOverlay(Options.TransportOptions transport, Map<String, Object> nativeOptions) {
            return new SpeechRequest(model, text, voice, format, speed, language, instructions, timestamps,
                    nativeOptions, transport, apiKey);
        }

        /** A copy carrying {@code next} as its model (MediaRequest.withModel). */
        public SpeechRequest withModel(Model next) {
            return new SpeechRequest(next, text, voice, format, speed, language, instructions, timestamps, native_,
                    http, apiKey);
        }
    }

    /** Input accepted by {@code Speech.request} and the calls; a {@code SpeechRequest} is also a valid input. */
    public record SpeechRequestInput(
            Model model,
            String text,
            Object voice,
            String format,
            Double speed,
            String language,
            String instructions,
            Boolean timestamps,
            Map<String, Object> native_,
            Options.TransportOptions http,
            Object apiKey) {}

    /** The complete audio. Headerless PCM carries {@code info.encoding}, {@code info.sampleRate}, {@code info.channels}. */
    public record SpeechResponse(
            Media.Asset audio, List<SpeechTimestamp> timestamps, Usage usage, Map<String, Map<String, Object>> native_) {}

    /** Audio chunk event. */
    public record SpeechAudioDeltaEvent(String type, byte[] chunk) implements SpeechEvent {
        public SpeechAudioDeltaEvent(byte[] chunk) {
            this("audio-delta", chunk);
        }
    }

    /** Timestamps event. */
    public record SpeechTimestampsEvent(String type, List<SpeechTimestamp> items) implements SpeechEvent {
        public SpeechTimestampsEvent(List<SpeechTimestamp> items) {
            this("timestamps", items);
        }
    }

    /** Finish event; {@code audio} is every {@code audio-delta} chunk concatenated. */
    public record SpeechFinishEvent(String type, Media.Asset audio, Usage usage, Map<String, Map<String, Object>> native_)
            implements SpeechEvent {
        public SpeechFinishEvent(Media.Asset audio, Usage usage, Map<String, Map<String, Object>> native_) {
            this("finish", audio, usage, native_);
        }
    }

    /** Speech stream event: a progress event, audio delta, timestamps, or finish. */
    public interface SpeechEvent {
        String type();
    }

    /** Folds a finished speech stream into its response; fails with an incomplete-stream error when there is no finish. */
    public static Effect<SpeechResponse, AIError> collectSpeechResponse(List<SpeechEvent> events) {
        SpeechFinishEvent finish = null;
        for (SpeechEvent event : events) if (event instanceof SpeechFinishEvent f) finish = f;
        if (finish == null)
            return Effect.fail(new AIError(new InvalidProviderOutputError(
                    "The speech stream completed without a finish event", null, null, null, "incomplete-stream", null)));
        List<SpeechTimestamp> timestamps = events.stream()
                .filter(e -> e instanceof SpeechTimestampsEvent)
                .flatMap(e -> ((SpeechTimestampsEvent) e).items().stream())
                .toList();
        return Effect.succeed(new SpeechResponse(finish.audio(), timestamps.isEmpty() ? null : timestamps,
                finish.usage(), finish.native_()));
    }

    /** Normalize speech request input into a plain {@code SpeechRequest}. */
    public static SpeechRequest request(SpeechRequestInput input) {
        return new SpeechRequest(input.model(), input.text(), input.voice(), input.format(), input.speed(),
                input.language(), input.instructions(), input.timestamps(), input.native_(), input.http(), input.apiKey());
    }

    private static Effect<SpeechRequest, AIError> requestEffect(SpeechRequestInput input) {
        return MediaModel.requestParser((Object value) -> (SpeechRequest) value).apply(() -> request(input));
    }

    /** Runs a speech request through the AI service and returns the complete response. */
    public static Effect<SpeechResponse, AIError> generate(SpeechRequestInput input) {
        return requestEffect(input).flatMap(request -> AIService.TAG.use(ai -> ai.speech().generate(request, null)));
    }

    /** Streams a speech request's events through the AI service. */
    public static Stream<SpeechEvent, AIError> stream(SpeechRequestInput input) {
        return Stream.unwrap(requestEffect(input).flatMap(request ->
                AIService.TAG.use(ai -> Effect.succeed(castStream(ai.speech().stream(request, null))))));
    }

    @SuppressWarnings("unchecked")
    private static Stream<SpeechEvent, AIError> castStream(Stream<?, ?> events) {
        return (Stream<SpeechEvent, AIError>) events;
    }
}
