package opencode.core.plugin;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Port of core/test/plugin/worktree.test.ts. Upstream registers a Promise-style worktree strategy through
 * PluginPromise.fromPromise(Plugin.define(...)) and checks that interrupting the Effect aborts the AbortSignal.
 */
class WorktreeTest {
    @Test
    @Disabled("needs: opencode/packages/plugin (Plugin.define, effect/worktree) + core/src/plugin/promise.ts (PluginPromise) + core/test/plugin/host.ts")
    @DisplayName("Promise worktree callbacks receive interruption through their AbortSignal")
    void promiseWorktreeCallbacksReceiveInterruption() {}
}
