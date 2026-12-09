package opencode.core.plugin.provider.claudeagent.claude;

/**
 * Upstream core/src/plugin/provider/claude-agent/claude/agent-sdk.workerd.ts: workerd cannot spawn the claude process,
 * and the Claude Agent plugin skips itself there. Loading the module throws upstream.
 */
public final class AgentSdkWorkerd {
    private AgentSdkWorkerd() {}

    public static UnsupportedOperationException unavailable() {
        return new UnsupportedOperationException("The Claude Agent SDK is unavailable on the workerd runtime");
    }

    /** Equivalent of evaluating the module: always throws. */
    public static void load() {
        throw unavailable();
    }
}
