package opencode.ai.protocols.utils;

// Port of ai/src/protocols/utils/speech-stream.ts (`export * as SpeechStream`).
//
// Audio accumulation and the speech events shared by the speech protocols: audio deltas, timestamps, container and PCM
// describers, and the finish step that concatenates every chunk into one asset.

import effect4j.Effect;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import opencode.ai.Media;
import opencode.ai.Speech.SpeechAudioDeltaEvent;
import opencode.ai.Speech.SpeechEvent;
import opencode.ai.Speech.SpeechFinishEvent;
import opencode.ai.Speech.SpeechTimestamp;
import opencode.ai.Speech.SpeechTimestampsEvent;
import opencode.ai.route.MediaProtocol;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Events.Experimental;
import opencode.ai.schema.Events.Usage;
import opencode.ai.utils.Bytes;

public final class SpeechStream {
    private SpeechStream() {}

    /** Upstream {@code Audio}: {@code chunks} is appended in place; the route creates fresh state through {@code initial}. */
    public interface Audio {
        List<byte[]> chunks();
    }

    /** A record-level parser step: the new state, the events it produced, and the frame's text. */
    @FunctionalInterface
    public interface OnRecord<State> {
        Effect<MediaProtocol.Step<State, SpeechEvent>, AIError> apply(State state, String frame);
    }

    /** Empty chunks (keep-alive records) emit nothing. */
    public static <State extends Audio> MediaProtocol.Step<State, SpeechEvent> delta(State state, byte[] chunk) {
        if (chunk.length == 0) return new MediaProtocol.Step<>(state, List.of());
        state.chunks().add(chunk);
        return new MediaProtocol.Step<>(state, List.of(new SpeechAudioDeltaEvent(chunk)));
    }

    /** A frame is a text record (routed to {@code onRecord}) or raw bytes (an audio delta). */
    public static <State extends Audio> MediaProtocol.StepFn<State, Object, SpeechEvent> step(OnRecord<State> onRecord) {
        return (state, frame) -> frame instanceof String text
                ? onRecord.apply(state, text)
                : Effect.succeed(delta(state, (byte[]) frame));
    }

    /** Timestamps for the texts; missing starts and ends are zero. Empty texts emit nothing. */
    public static List<SpeechEvent> timestamps(List<String> texts, List<Double> starts, List<Double> ends) {
        if (texts.isEmpty()) return List.of();
        List<SpeechTimestamp> items = new ArrayList<>();
        for (int index = 0; index < texts.size(); index++) {
            items.add(new SpeechTimestamp(texts.get(index),
                    index < starts.size() && starts.get(index) != null ? starts.get(index) : 0.0,
                    index < ends.size() && ends.get(index) != null ? ends.get(index) : 0.0));
        }
        return List.of(new SpeechTimestampsEvent(items));
    }

    /**
     * The voice's ID: a string voice is the ID, an object voice carries it in {@code id}. Null when absent.
     */
    public static String voiceID(Object voice) {
        if (voice instanceof Map<?, ?> map) {
            Object id = map.get("id");
            return id == null ? null : String.valueOf(id);
        }
        return voice == null ? null : String.valueOf(voice);
    }

    private static final Map<String, String> CONTAINER_MEDIA_TYPES = Map.of(
            "mp3", "audio/mpeg",
            "wav", "audio/wav",
            "opus", "audio/ogg",
            "aac", "audio/aac",
            "flac", "audio/flac");

    /** A container's media type (null for an unknown format) and its info. */
    public record Container(String mediaType, Media.Info info) {}

    public static Container container(String format, Double sampleRate) {
        return new Container(CONTAINER_MEDIA_TYPES.get(format), new Media.Info(null, null, null, sampleRate, null, null,
                format));
    }

    private static final Map<String, String> PCM_MEDIA_TYPES = Map.of(
            "pcm_s16le", "audio/pcm",
            "pcm_f32le", "audio/pcm",
            "pcm_mulaw", "audio/mulaw",
            "pcm_alaw", "audio/alaw");

    /** Headerless PCM: its media type (the declared one when given) and info, with one channel. */
    public static Container pcm(String encoding, Double sampleRate, String mediaType) {
        String type = mediaType != null ? mediaType : PCM_MEDIA_TYPES.get(encoding);
        return new Container(type, new Media.Info(null, null, null, sampleRate, 1.0, encoding, "pcm"));
    }

    private static final Pattern RATE = Pattern.compile("rate=(\\d+)", Pattern.CASE_INSENSITIVE);

    /** The {@code rate=N} parameter of a media type, or null. */
    public static Double sampleRate(String mediaType) {
        Matcher match = RATE.matcher(mediaType == null ? "" : mediaType);
        return match.find() ? Double.parseDouble(match.group(1)) : null;
    }

    /** The finish step's inputs: a declared media type, the container info, usage, native payload and failure detail. */
    public record Output(String mediaType, Media.Info info, Usage usage, Map<String, Map<String, Object>> nativeMap,
            String detail) {}

    /**
     * Finish: every chunk concatenated into one audio asset. A declared {@code mediaType} wins over sniffing: headerless
     * PCM can start with bytes that look like an MPEG frame sync. Fails when no audio arrived.
     */
    public static Effect<List<SpeechEvent>, AIError> finish(MediaProtocol.Identity route, Audio state, Output output) {
        if (state.chunks().isEmpty())
            return Effect.fail(route.frameError("The provider returned no audio"
                    + (output.detail() == null ? "" : " (" + output.detail() + ")"), null, null));
        Media.Asset audio = Media.bytes(Bytes.concatBytes(state.chunks()), output.mediaType(),
                new Media.AssetOptions(output.info(), null, null, null));
        return Effect.succeed(List.of(new SpeechFinishEvent(audio, output.usage(), output.nativeMap())));
    }

    private static final Pattern NUMBER = Pattern.compile("^[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?$");

    /**
     * A usage object that counts the provider's header value (units {@code inputCharacters} or {@code planCredits}),
     * read like upstream {@code Number(value)}: blank is zero. Null when the value is not a number.
     */
    public static Usage headerUsage(String unit, String value) {
        String text = value == null ? "" : value.trim();
        double amount;
        if (text.isEmpty()) amount = 0;
        else if (NUMBER.matcher(text).matches()) amount = Double.parseDouble(text);
        else return null;
        return MediaUsage.of(null, null, null, null, null,
                new Experimental("inputCharacters".equals(unit) ? amount : null,
                        "planCredits".equals(unit) ? amount : null),
                null);
    }
}
