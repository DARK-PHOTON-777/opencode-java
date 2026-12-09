package opencode.core.plugin.provider.claudeagent.claude;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Port of core/test/plugin/provider/claude-agent/claude/sync.test.ts (describe "recorded history sync"). */
class SyncTest {
    @Test
    @DisplayName("catches up once, saves transcript boundaries, then continues without replaying history")
    @Disabled("needs: packages/core/test/plugin/provider/claude-agent/lib/{fake-claude,sessions,tools}.ts, sync/catch-up, checkpoints, decide, convert-to-claude-message")
    void catchesUpOnce() {}
}
