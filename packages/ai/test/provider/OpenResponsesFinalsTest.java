package opencode.ai.protocols;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Port of test/provider/open-responses-finals.test.ts (12 expanded cases; 6 source-level). */
class OpenResponsesFinalsTest {
    @Nested
    @DisplayName("Open Responses completed item text")
    class CompletedItemText {
        @Test
        @DisplayName("replaces streamed text with completed item text \"Draft expanded\"")
        @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
        void replacesStreamedTextWithCompleted0() {
            throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
        }

        @Test
        @DisplayName("replaces streamed text with completed item text \"D\"")
        @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
        void replacesStreamedTextWithCompleted1() {
            throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
        }

        @Test
        @DisplayName("replaces streamed text with completed item text \"Replacement\"")
        @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
        void replacesStreamedTextWithCompleted2() {
            throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
        }

        @Test
        @DisplayName("replaces streamed text with completed item text \"\"")
        @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
        void replacesStreamedTextWithCompleted3() {
            throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
        }

        @Test
        @DisplayName("joins completed text and refusal parts without streamed text")
        @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
        void joinsCompletedTextAndRefusal() {
            throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
        }

        @Test
        @DisplayName("does not create an empty text fragment for an empty completed message")
        @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
        void noEmptyTextFragmentForEmptyCompleted() {
            throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
        }

    }

    @Nested
    @DisplayName("Open Responses completed item reasoning")
    class CompletedItemReasoning {
        @Test
        @DisplayName("uses summary at item completion")
        @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
        void usesReasoningSummary() {
            throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
        }

        @Test
        @DisplayName("uses raw text at item completion")
        @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
        void usesReasoningRawText() {
            throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
        }

        @Test
        @DisplayName("uses streamed fallback at item completion")
        @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
        void usesReasoningStreamedFallback() {
            throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
        }

        @Test
        @DisplayName("replaces only the still-open summary without repeating earlier text")
        @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
        void replacesOnlyStillOpenSummary() {
            throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
        }

    }

    @Test
    @DisplayName("keeps streamed text when part finals are followed by response.completed without item completion")
    @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
    void keepsStreamedTextCompleted() {
        throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
    }

    @Test
    @DisplayName("keeps streamed text when part finals are followed by response.incomplete without item completion")
    @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
    void keepsStreamedTextIncomplete() {
        throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
    }

}
