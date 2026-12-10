package opencode.ai.protocols;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Mirrors test/provider/embedding.recorded.test.ts (1 cases). Recorded tests need the HTTP recorder, which is not ported yet. */
class OpenAIEmbeddingsRecordedTest {

    @Nested
    @DisplayName("Embedding recorded")
    class Recorded {

        @Test
        @Disabled("needs: opencode/packages/ai/test/recorded-test.ts (HTTP recorder), opencode/packages/ai/src/protocols/openai-embeddings.ts")
        @DisplayName("embeds text with requested dimensions")
        void embedsTextWithRequestedDimensions() {}
    }
}
