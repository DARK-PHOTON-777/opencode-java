package opencode.ai.protocols;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Port of test/provider/open-responses-errors.test.ts (7 expanded cases; 5 source-level). */
class OpenResponsesErrorsTest {
    @Test
    @DisplayName("decodes error frames verbatim in shared SSE and WebSocket decoding")
    @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
    void decodesErrorFramesVerbatim() {
        throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
    }

    @Test
    @DisplayName("reads untyped error envelopes as error events and ignores other untyped frames")
    @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
    void readsUntypedErrorEnvelopes() {
        throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
    }

    @Test
    @DisplayName("extracts error details from every shape and falls back to the raw frame")
    @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
    void extractsErrorDetails() {
        throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
    }

    @Test
    @DisplayName("preserves string error messages and raw bodies through openai Responses")
    @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
    void preservesStringErrorsOpenai() {
        throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
    }

    @Test
    @DisplayName("preserves string error messages and raw bodies through xai Responses")
    @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
    void preservesStringErrorsXai() {
        throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
    }

    @Test
    @DisplayName("preserves string error messages and raw bodies through azure Responses")
    @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
    void preservesStringErrorsAzure() {
        throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
    }

    @Test
    @DisplayName("retains classification and original error bodies through Meta and generic Responses routes")
    @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
    void retainsClassificationMetaAndGeneric() {
        throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
    }

}
