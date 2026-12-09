package opencode.ai;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Upstream {@code packages/ai/test/effort-updates.test.ts}: 27 test call sites, one {@code @Test} each, titles verbatim.
 * Bodies are not translated yet; each case needs the route and provider stack (effort-updates.ts) and is {@code @Disabled}.
 */
@DisplayName("EffortUpdates")
class EffortUpdatesTest {
    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("keeps the request identity without markers and for protocols that lower them")
    void case001() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("compiles markers away for protocols without per-message effort")
    void case002() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("walks the tail breakpoint back past a trailing effort marker")
    void case003() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("lowers markers to per-turn system messages and freezes the top-level effort")
    void case004() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("omits the frozen effort for the model default and sends `high` for a switch back to it")
    void case005() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("requests the mid-conversation output config beta only when markers are sent")
    void case006() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("moves a marker between a tool call and its result after the result")
    void case007() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("releases a held system update next to an effort marker as one valid section")
    void case008() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("falls back to a plain top-level effort when history drifted from the current effort")
    void case009() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("${supported ? \"lowers\" : \"strips\"} markers for ${id}")
    void case010() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("honors the compatibility override in both directions")
    void case011() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("strips markers when thinking is disabled or between_tools")
    void case012() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("strips markers for Opus 5.0 on Bedrock Mantle Messages while lowering Opus 5.5")
    void case013() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("lowers markers on the Vertex Anthropic route for models that support them")
    void case014() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("lowers markers to configuration_update items and freezes reasoning.effort")
    void case015() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("coalesces consecutive updates so the newest wins")
    void case016() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("omits reasoning.effort for the model default and sends `medium` for a switch back to it")
    void case017() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("falls back to a plain top-level effort when history drifted from the current effort")
    void case018() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("strips markers when automatic context management is enabled")
    void case019() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("strips markers when the body overlay selects pro reasoning mode")
    void case020() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("strips markers when provider options select pro reasoning mode")
    void case021() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("${supported ? \"lowers\" : \"strips\"} markers for ${id}")
    void case022() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("honors the compatibility override in both directions")
    void case023() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("lowers markers to configuration_update items and freezes reasoning.effort for opted-in models")
    void case024() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("strips markers unless the model opts in")
    void case025() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("covers every wrapping API")
    void case026() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("${label} sends effort updates only for models that opt in")
    void case027() {}

}
