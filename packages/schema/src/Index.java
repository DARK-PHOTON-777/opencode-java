package opencode.schema;

import java.util.List;

/**
 * Upstream {@code schema/src/index.ts}: barrel module re-exporting every namespace of the schema package.
 *
 * <p>Java has no re-export; each re-exported namespace is the same-package class of the same name
 * ({@code Agent}, {@code Config}, {@code Event}, ..., {@code Prompt}, {@code PromptInput}) and the trailing
 * {@code export * from "./schema.js"} is {@link opencode.schema.Schema}. This class only records the export list.
 */
public final class Index {
    private Index() {}

    /** Names exported by index.ts, in upstream order (the final entry stands for {@code export * from "./schema.js"}). */
    public static final List<String> exports = List.of(
        "Agent", "Artifact", "Command", "Config", "Connection", "Credential", "Environment", "Event", "FileSystem",
        "Form", "Integration", "LLM", "Location", "Mcp", "Model", "Money", "Permission", "PermissionSaved", "Project",
        "Worktree", "Provider", "Reference", "Rpc", "WebSearch", "Session", "Vcs", "SessionInbox", "SessionError",
        "SessionMessage", "SessionContextUsage", "SessionStats", "SessionTransfer", "Snapshot", "Shell", "Skill",
        "TokenUsage", "Pty", "PersistentPty", "PtyTicket", "Question", "Workspace", "Prompt", "PromptMention",
        "FileSource", "FileAttachment", "MediaRef", "MediaFileAttachment", "Attachment", "AgentAttachment",
        "PromptInput");
}
