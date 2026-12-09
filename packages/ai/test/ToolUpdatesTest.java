package opencode.ai;

// Port of ai/test/tool-updates.test.ts. Case-for-case titles; bodies still need translating (see port/status/m10-ai-05.md).

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

class ToolUpdatesTest {
    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("builds an empty system message whose tools field round-trips through the schema")
    void case001() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("stores definitions for tool objects and names for removals")
    void case002() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("folds every marker in history order on a route without in-place changes")
    void case003() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("keeps the request identity without markers")
    void case004() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("with updates unset, folds up to the last marker the model can't take in place")
    void case005() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("with updates unset, folds up to the last marker the model can't take in place")
    void case006() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("with updates unset, folds up to the last marker the model can't take in place")
    void case007() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("with updates unset, folds up to the last marker the model can't take in place")
    void case008() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("with updates unset, folds up to the last marker the model can't take in place")
    void case009() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("with updates unset, folds up to the last marker the model can't take in place")
    void case010() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("with updates unset, folds up to the last marker the model can't take in place")
    void case011() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("keeps additions after the last removal in place when only additions are supported")
    void case012() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("counts adding a tool removed earlier as a replacement")
    void case013() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("treats removing and adding the same name in one marker as a replacement")
    void case014() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("drops removals of unknown names and markers that change nothing")
    void case015() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("folds markers before the conversation starts into the leading declaration")
    void case016() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("counts redefining a namespace without some of its tools as a removal")
    void case017() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("top-level tools compile the same as a Message.tools marker that leads the history")
    void case018() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("folding every marker matches listing the final tools up front, with no empty system message")
    void case019() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("tool objects send the same definition from top-level tools and Message.tools")
    void case020() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("forward the tool update encoding")
    void case021() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("walks the tail breakpoint back past a trailing tools marker")
    void case022() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("lowers markers to native system messages and keeps the top-level tools")
    void case023() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("redefines a tool with a same-name addition and re-adds a removed one")
    void case024() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("removes the tools a redefined namespace leaves out")
    void case025() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("adds tools in place with no top-level tools and keeps tool_choice")
    void case026() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("folds markers that no user message or tool result would precede, keeping later ones in place")
    void case027() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("sends several removals as blocks in one message and nothing for unknown names")
    void case028() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("moves a marker between a tool call and its result after the result")
    void case029() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("requests the inline tools beta only when markers are sent")
    void case030() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("folds markers when the model lacks updates or system updates")
    void case031() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("declares every tool in a leading additional_tools item and leaves top-level tools out")
    void case032() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("adds and redefines tools with later items, each after an incremental hint")
    void case033() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("sends the first item without a hint when no tools lead the request")
    void case034() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("announces removals, lists them in later hints until re-added, and keeps them declared")
    void case035() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("sends a redefinition and a removal in one marker as an item and an announcement")
    void case036() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("folds removals when the model doesn't list remove")
    void case037() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("folds redefinitions when the model lists replace without add")
    void case038() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("folds redefinitions when the model only lists add")
    void case039() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("keeps hosted tools top-level and folds changes to them")
    void case040() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("keeps tool_choice for tools declared only in additional_tools")
    void case041() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("sends a marker's own text after its tool changes")
    void case042() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("adds freeform tools as custom tools and replays their calls as custom tool calls")
    void case043() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("folds tool changes alongside automatic context_management compaction")
    void case044() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }


    @Test
    @Disabled("needs: opencode/packages/ai/src/route/client.ts, providers/*, testing.ts")
    @DisplayName("keeps top-level tools and folds markers without updates")
    void case045() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

}
