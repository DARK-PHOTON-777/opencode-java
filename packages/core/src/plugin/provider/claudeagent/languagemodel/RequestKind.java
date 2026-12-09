package opencode.core.plugin.provider.claudeagent.languagemodel;

/** Port of claude-agent/language-model/request-kind.ts (namespace RequestKind). */
public final class RequestKind {
    private RequestKind() {}

    public static final String HEADER = "x-opencode-claude-agent-kind";
    public static final String SESSION_HEADER = "x-opencode-session-id";
    public static final String FORK_HEADER = "x-opencode-claude-agent-fork-source";
}
