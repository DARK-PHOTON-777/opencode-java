package opencode.ai.protocols;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Mirrors test/provider/openai-transcription.recorded.test.ts (4 cases). Recorded tests need the HTTP recorder, which is not ported yet. */
class OpenAITranscriptionRecordedTest {

    @Nested
    @DisplayName("OpenAI Transcription recorded")
    class Recorded {

        @Test
        @Disabled("needs: opencode/packages/ai/test/recorded-test.ts (HTTP recorder), opencode/packages/ai/src/protocols/openai-transcription.ts")
        @DisplayName("transcribes with a language hint")
        void transcribesWithALanguageHint() {}

        @Test
        @Disabled("needs: opencode/packages/ai/test/recorded-test.ts (HTTP recorder), opencode/packages/ai/src/protocols/openai-transcription.ts")
        @DisplayName("streams text deltas")
        void streamsTextDeltas() {}

        @Test
        @Disabled("needs: opencode/packages/ai/test/recorded-test.ts (HTTP recorder), opencode/packages/ai/src/protocols/openai-transcription.ts")
        @DisplayName("diarizes speakers into segments")
        void diarizesSpeakersIntoSegments() {}

        @Test
        @Disabled("needs: opencode/packages/ai/test/recorded-test.ts (HTTP recorder), opencode/packages/ai/src/protocols/openai-transcription.ts")
        @DisplayName("returns whisper word timestamps")
        void returnsWhisperWordTimestamps() {}
    }
}
