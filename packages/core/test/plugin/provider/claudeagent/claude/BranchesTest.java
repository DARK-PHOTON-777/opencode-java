package opencode.core.plugin.provider.claudeagent.claude;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Port of core/test/plugin/provider/claude-agent/claude/branches.test.ts (describe "Claude history branches"). */
class BranchesTest {
    @Test
    @DisplayName("a failed compaction deletes its temporary branch and keeps the unmodified primary history resumable")
    @Disabled("needs: packages/core/test/plugin/provider/claude-agent/lib/{fake-claude,sessions,tools}.ts, sync/catch-up, checkpoints, decide, convert-to-claude-message")
    void case1() {}

    @Test
    @DisplayName("a branch is forked and deleted in the chat's own Claude config folder")
    @Disabled("needs: packages/core/test/plugin/provider/claude-agent/lib/{fake-claude,sessions,tools}.ts, sync/catch-up, checkpoints, decide, convert-to-claude-message")
    void case2() {}

    @Test
    @DisplayName("a fork finds its source after reload and rebuilds safely if that transcript has disappeared")
    @Disabled("needs: packages/core/test/plugin/provider/claude-agent/lib/{fake-claude,sessions,tools}.ts, sync/catch-up, checkpoints, decide, convert-to-claude-message")
    void case3() {}

    @Test
    @DisplayName("undo resends an unchanged question, then branches again using remapped checkpoints")
    @Disabled("needs: packages/core/test/plugin/provider/claude-agent/lib/{fake-claude,sessions,tools}.ts, sync/catch-up, checkpoints, decide, convert-to-claude-message")
    void case4() {}

    @Test
    @DisplayName("an edited earlier reply forks before it and sends the edited history")
    @Disabled("needs: packages/core/test/plugin/provider/claude-agent/lib/{fake-claude,sessions,tools}.ts, sync/catch-up, checkpoints, decide, convert-to-claude-message")
    void case5() {}

    @Test
    @DisplayName("cancelling one generate branch leaves another and the primary session usable, and deletes both temporary branches")
    @Disabled("needs: packages/core/test/plugin/provider/claude-agent/lib/{fake-claude,sessions,tools}.ts, sync/catch-up, checkpoints, decide, convert-to-claude-message")
    void case6() {}

    @Test
    @DisplayName("compaction leaves a parked tool turn running and the next primary request starts from the summary")
    @Disabled("needs: packages/core/test/plugin/provider/claude-agent/lib/{fake-claude,sessions,tools}.ts, sync/catch-up, checkpoints, decide, convert-to-claude-message")
    void case7() {}

}
