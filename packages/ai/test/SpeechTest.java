package opencode.ai;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Upstream {@code ai/test/speech.test.ts}. All ten cases drive the AI service through the HTTP layer and the provider
 * speech routes, which are sibling batches not on disk yet, so they are present but disabled to keep the count equal.
 */
class SpeechTest {

    @Nested
    @DisplayName("Speech")
    class SpeechSuite {

        @Test
        @Disabled("needs: packages/ai/src/protocols/google-speech.ts, ai-service.ts, test/lib/http.ts")
        @DisplayName("preserves Google's WAV output instead of describing it as raw PCM")
        void preservesGoogleWavOutputInsteadOfDescribingItAsRawPcm() {}

        @Test
        @Disabled("needs: packages/ai/src/protocols/openai-speech.ts, ai-service.ts")
        @DisplayName("describes OpenAI audio in the format the request body actually asked for")
        void describesOpenAiAudioInTheFormatTheRequestBodyActuallyAskedFor() {}

        @Test
        @Disabled("needs: packages/ai/src/protocols/deepgram-speech.ts, ai-service.ts")
        @DisplayName("describes Deepgram raw encodings in their default WAV container")
        void describesDeepgramRawEncodingsInTheirDefaultWavContainer() {}

        @Test
        @Disabled("needs: packages/ai/src/protocols/deepgram-speech.ts, ai-service.ts")
        @DisplayName("always gives headerless Deepgram PCM a sample rate")
        void alwaysGivesHeaderlessDeepgramPcmASampleRate() {}

        @Test
        @Disabled("needs: packages/ai/src/protocols/google-speech.ts, ai-service.ts")
        @DisplayName("rejects raw PCM for Gemini 3.8 unary requests before sending")
        void rejectsRawPcmForGemini38UnaryRequestsBeforeSending() {}

        @Test
        @Disabled("needs: packages/ai/src/providers/*.ts (speech capability checks), ai-service.ts")
        @DisplayName("rejects what a provider cannot produce before sending anything")
        void rejectsWhatAProviderCannotProduceBeforeSendingAnything() {}

        @Test
        @Disabled("needs: packages/ai/src/providers/*.ts (timestamps capability), ai-service.ts")
        @DisplayName("treats timestamps: false as not asking for timestamps on routes that cannot return them")
        void treatsTimestampsFalseAsNotAskingForTimestampsOnRoutesThatCannotReturnThem() {}

        @Test
        @Disabled("needs: packages/ai/src/schema/errors.ts (HttpContext), ai-service.ts, stream decoding")
        @DisplayName("classifies stream failures and keeps the provider payload and HTTP context")
        void classifiesStreamFailuresAndKeepsTheProviderPayloadAndHttpContext() {}

        @Test
        @Disabled("needs: packages/ai/src/protocols/openai-speech.ts (stream decoding)")
        @DisplayName("ignores unknown OpenAI speech stream events")
        void ignoresUnknownOpenAiSpeechStreamEvents() {}

        @Test
        @Disabled("needs: packages/ai/src/protocols/elevenlabs-speech.ts (stream decoding)")
        @DisplayName("parses ElevenLabs timestamped records split across network chunks")
        void parsesElevenLabsTimestampedRecordsSplitAcrossNetworkChunks() {}
    }
}
