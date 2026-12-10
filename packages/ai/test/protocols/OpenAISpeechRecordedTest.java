package opencode.ai.protocols;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Mirrors test/provider/openai-speech.recorded.test.ts (2 cases). Recorded tests need the HTTP recorder, which is not ported yet. */
class OpenAISpeechRecordedTest {

    @Nested
    @DisplayName("OpenAI Speech recorded")
    class Recorded {

        @Test
        @Disabled("needs: opencode/packages/ai/test/recorded-test.ts (HTTP recorder), opencode/packages/ai/src/protocols/openai-speech.ts")
        @DisplayName("generates speech")
        void generatesSpeech() {}

        @Test
        @Disabled("needs: opencode/packages/ai/test/recorded-test.ts (HTTP recorder), opencode/packages/ai/src/protocols/openai-speech.ts")
        @DisplayName("streams speech")
        void streamsSpeech() {}
    }
}
