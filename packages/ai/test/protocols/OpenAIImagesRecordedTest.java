package opencode.ai.protocols;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Mirrors test/provider/openai-images.recorded.test.ts (3 cases). Recorded tests need the HTTP recorder, which is not ported yet. */
class OpenAIImagesRecordedTest {

    @Nested
    @DisplayName("OpenAI Images recorded")
    class Recorded {

        @Test
        @Disabled("needs: opencode/packages/ai/test/recorded-test.ts (HTTP recorder), opencode/packages/ai/src/protocols/openai-images.ts")
        @DisplayName("generates an image")
        void generatesAnImage() {}

        @Test
        @Disabled("needs: opencode/packages/ai/test/recorded-test.ts (HTTP recorder), opencode/packages/ai/src/protocols/openai-images.ts")
        @DisplayName("edits an image")
        void editsAnImage() {}

        @Test
        @Disabled("needs: opencode/packages/ai/test/recorded-test.ts (HTTP recorder), opencode/packages/ai/src/protocols/openai-images.ts")
        @DisplayName("streams a partial image before the final image")
        void streamsAPartialImageBeforeTheFinalImage() {}
    }
}
