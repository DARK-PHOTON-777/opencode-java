package opencode.ai;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Upstream {@code packages/ai/test/embedding.test.ts}: 15 test call sites, one {@code @Test} each, titles verbatim.
 * Bodies are not translated yet; each case needs the route and provider stack (Embedding (embedding.ts)) and is {@code @Disabled}.
 */
@DisplayName("Embedding")
class EmbeddingTest {
    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("sends text values to OpenAI and returns vectors in value order")
    void case001() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("sends host fields through a custom OpenAI-compatible endpoint and decodes base64 vectors")
    void case002() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("rejects media values before sending them to OpenAI")
    void case003() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("rejects an empty value list")
    void case004() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("fails when the host returns a different number of vectors")
    void case005() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("batches Google values as one content each and maps inputType to taskType")
    void case006() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("lets a Google taskType option replace the inputType mapping and sends settings")
    void case007() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("splits more than 100 Google values across batches and joins them in order")
    void case008() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("sends one Vertex embedContent request per value with embedContentConfig")
    void case009() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("rejects Vertex Express Mode keys for embedContent")
    void case010() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("sends Vertex text embedding models through :predict with instances and parameters")
    void case011() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("sends gemini-embedding-001 on Vertex one text per :predict request")
    void case012() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("splits more than 250 Vertex :predict values")
    void case013() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("rejects media values before sending them to Vertex :predict")
    void case014() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("sends tuned Vertex embedding endpoints through :predict")
    void case015() {}

}
