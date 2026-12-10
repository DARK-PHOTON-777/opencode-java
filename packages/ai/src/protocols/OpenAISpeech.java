package opencode.ai.protocols;

// Port of ai/src/protocols/openai-speech.ts (`export const OpenAISpeech = { protocol, api }`).
//
// OpenAI's speech endpoint. `stream_format: "sse"` streams audio deltas as SSE events; `tts-1` and `tts-1-hd` stream the
// raw audio body instead. Event frames are read through Jackson; unknown event types are ignored.

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Effect;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import opencode.ai.Api;
import opencode.ai.Media;
import opencode.ai.route.Media.Addressed;
import opencode.ai.Speech;
import opencode.ai.Speech.SpeechEvent;
import opencode.ai.protocols.utils.MediaUsage;
import opencode.ai.protocols.utils.SpeechStream;
import opencode.ai.route.Framing;
import opencode.ai.route.MediaProtocol;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Options;

public final class OpenAISpeech {
    private OpenAISpeech() {}

    public static final String DEFAULT_BASE_URL = "https://api.openai.com/v1";
    public static final String PATH = "/audio/speech";
    /** {@code pcm} is raw 24 kHz, 16-bit signed little-endian mono samples without a header. */
    static final double PCM_SAMPLE_RATE = 24000;

    private static final ObjectMapper MAPPER = new ObjectMapper();
    static final MediaProtocol.Identity ROUTE = MediaProtocol.identity("openai-speech", "OpenAI Speech", "openai");

    private static final Set<String> EVENT_TYPES = Set.of("speech.audio.delta", "speech.audio.done");
    private static final Set<String> FORMATS = Set.of("mp3", "opus", "aac", "flac", "wav", "pcm");
    private static final Pattern TTS1 = Pattern.compile("^tts-1(-hd)?(-|$)");

    /** Parser state: the audio so far, whether the stream reported done, and the usage it reported. */
    public record State(List<byte[]> chunks, boolean done, Usage usage) implements SpeechStream.Audio {}

    /** {@code sse} is not supported for {@code tts-1} or {@code tts-1-hd}; those models stream the raw audio body. */
    static boolean supportsSse(String model) {
        return !TTS1.matcher(model).find();
    }

    /** {@code fromRequest}: the JSON body, after the unsupported timestamps and format checks. */
    static Effect<MediaProtocol.Body, AIError> fromRequest(Addressed<Speech.SpeechRequest> addressed) {
        Speech.SpeechRequest request = addressed.base();
        if (Boolean.TRUE.equals(request.timestamps()))
            return Effect.fail(ROUTE.unsupported("media.timestamps", ROUTE.name() + " does not return timestamps"));
        if (request.format() != null && !FORMATS.contains(request.format()))
            return Effect.fail(ROUTE.unsupported("media.format", ROUTE.name()
                    + " supports the mp3, opus, aac, flac, wav, and pcm formats, not \"" + request.format() + "\""));
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("model", request.model().id());
        fields.put("input", request.text());
        putIfPresent(fields, "voice", request.voice());
        putIfPresent(fields, "instructions", request.instructions());
        putIfPresent(fields, "response_format", request.format());
        putIfPresent(fields, "speed", request.speed());
        if (addressed.mode() == MediaProtocol.Mode.STREAM && supportsSse(request.model().id()))
            fields.put("stream_format", "sse");
        Map<String, Object> merged = Options.mergeJsonRecords(fields, request.native_(), httpBody(request.http()));
        return Effect.succeed(MediaProtocol.json(merged == null ? Map.of() : merged));
    }

    static Map<String, Object> httpBody(Options.TransportOptions transport) {
        return transport == null || transport.http() == null ? null : transport.http().body();
    }

    static void putIfPresent(Map<String, Object> fields, String key, Object value) {
        if (value != null) fields.put(key, value);
    }

    static boolean isSse(MediaProtocol.Body body) {
        return body instanceof MediaProtocol.Body.Json json && "sse".equals(json.value().get("stream_format"));
    }

    /** One stream event; unknown event types yield null (ignored). */
    static JsonNode decodeEvent(String frame) {
        try {
            JsonNode event = MAPPER.readTree(frame);
            JsonNode type = event == null ? null : event.get("type");
            if (type == null || !type.isTextual())
                throw new IllegalArgumentException("missing event type");
            return EVENT_TYPES.contains(type.asText()) ? event : null;
        } catch (Exception cause) {
            throw new IllegalStateException(ROUTE.name() + " sent an invalid stream event", cause);
        }
    }

    static Usage usage(JsonNode usage) {
        if (usage == null) return null;
        Double input = number(usage.get("input_tokens"));
        Double output = number(usage.get("output_tokens"));
        Double total = number(usage.get("total_tokens"));
        Integer outputTokens = output == null ? null : output.intValue();
        return MediaUsage.of(input, output, total, null, MediaUsage.audioFlow(null, outputTokens), null,
                Map.of("openai", MAPPER.convertValue(usage, Map.class)));
    }

    static Double number(JsonNode node) {
        return node != null && node.isNumber() ? node.asDouble() : null;
    }

    /** {@code onEvent}: audio deltas accumulate; a done event records the usage. */
    static Effect<MediaProtocol.Step<State, SpeechEvent>, AIError> onEvent(State state, String frame) {
        JsonNode event;
        try {
            event = decodeEvent(frame);
        } catch (IllegalStateException cause) {
            return Effect.fail(ROUTE.frameError(cause.getMessage(), frame, cause.getCause()));
        }
        if (event == null) return Effect.succeed(new MediaProtocol.Step<>(state, List.of()));
        if ("speech.audio.delta".equals(event.get("type").asText())) {
            JsonNode audio = event.get("audio");
            if (audio == null || !audio.isTextual())
                return Effect.fail(ROUTE.frameError(ROUTE.name() + " sent an invalid stream event", frame, null));
            try {
                return Effect.succeed(SpeechStream.delta(state, Base64.getDecoder().decode(audio.asText())));
            } catch (IllegalArgumentException cause) {
                return Effect.fail(ROUTE.frameError(ROUTE.name() + " sent an invalid stream event", frame, cause));
            }
        }
        JsonNode usage = event.get("usage");
        return Effect.succeed(new MediaProtocol.Step<>(
                new State(state.chunks(), true, usage == null || usage.isNull() ? null : usage(usage)),
                List.of()));
    }

    /** {@code finish}: fails without a done event on SSE; otherwise emits the audio with its container or PCM info. */
    static Effect<List<SpeechEvent>, AIError> finish(State state, MediaProtocol.ResponseContext<Speech.SpeechRequest> context) {
        MediaProtocol.Body body = context.context().body();
        if (isSse(body) && !state.done()) return Effect.fail(ROUTE.incomplete());
        // The sent body reflects `native` and `http.body` overrides of `format`.
        Object sent = body instanceof MediaProtocol.Body.Json json ? json.value().get("response_format") : null;
        String format = sent instanceof String s ? s : "mp3";
        SpeechStream.Container described = "pcm".equals(format)
                ? SpeechStream.pcm("pcm_s16le", PCM_SAMPLE_RATE, null)
                : SpeechStream.container(format, null);
        return SpeechStream.finish(ROUTE, state, new SpeechStream.Output(described.mediaType(), described.info(),
                state.usage(), null, null));
    }

    /** The protocol: a streamed media protocol whose frames are SSE events for {@code sse} bodies, raw bytes otherwise. */
    public static final MediaProtocol.Streamed<Speech.SpeechRequest, SpeechEvent, Object, State> protocol =
            MediaProtocol.stream(ROUTE, List.of("language"),
                    OpenAISpeech::fromRequest,
                    (bytes, context) -> isSse(context.body())
                            ? Framing.sse.frame().apply(bytes).map(frame -> (Object) frame)
                            : bytes.map(chunk -> (Object) chunk),
                    () -> new State(new ArrayList<>(), false, null),
                    SpeechStream.step(OpenAISpeech::onEvent),
                    OpenAISpeech::finish);

    /** The API any host of this format binds with its own base URL and auth. */
    public static final Api.Media api = Api.http(new Api.MediaInput("openai-speech", "speech", protocol, PATH, null));
}
