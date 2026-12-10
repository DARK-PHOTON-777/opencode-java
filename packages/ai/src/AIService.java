package opencode.ai;

import effect4j.Context;
import opencode.ai.Speech.SpeechEvent;
import opencode.ai.Speech.SpeechRequest;
import opencode.ai.Speech.SpeechResponse;
import opencode.ai.Transcription.TranscriptionEvent;
import opencode.ai.Transcription.TranscriptionRequest;
import opencode.ai.Transcription.TranscriptionResponse;
import opencode.ai.Video.VideoEvent;
import opencode.ai.Video.VideoRequest;
import opencode.ai.Video.VideoResponse;
import opencode.ai.route.Client;

/**
 * Upstream {@code ai-service.ts}: the {@code AI} service interface and its context tag ({@code @opencode/AI}).
 *
 * <p>TS {@code Interface extends TextOperations} is a record that carries the text operations as {@code text} and
 * exposes {@code compact}, {@code stream} and {@code generate} as accessors of it.
 */
public final class AIService {
    private AIService() {}

    /** Every operation: text ({@code compact}, {@code stream}, {@code generate}) at the top, media grouped by modality. */
    public record Interface(
            Client.TextOperations text,
            MediaClient.Interface<Image.ImageRequest, Image.ImageEvent, Image.ImageResponse> image,
            MediaClient.Interface<VideoRequest, VideoEvent, VideoResponse> video,
            MediaClient.Interface<SpeechRequest, SpeechEvent, SpeechResponse> speech,
            MediaClient.Interface<TranscriptionRequest, TranscriptionEvent, TranscriptionResponse> transcription,
            DecisionClient.Interface decision,
            EmbeddingClient.Interface embedding) {

        /** The text operation {@code compact} (upstream {@code TextOperations.compact}). */
        public Client.CompactMethod compact() {
            return text.compact();
        }

        /** The text operation {@code stream} (upstream {@code TextOperations.stream}). */
        public Client.StreamMethod stream() {
            return text.stream();
        }

        /** The text operation {@code generate} (upstream {@code TextOperations.generate}). */
        public Client.GenerateMethod generate() {
            return text.generate();
        }
    }

    /** The {@code AI} tag: {@code AIService.TAG.use(ai -> ...)} is the Java spelling of {@code AIService.use}. */
    public static final Context.Key<Interface> TAG = new Context.Key<>("@opencode/AI", Interface.class);
}
