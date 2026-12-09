package opencode.schema;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Upstream {@code export * as PromptInput from "./prompt-input.js"}. */
public final class PromptInput {
    private PromptInput() {}

    public static final Schema<Rec> FileAttachment = Schema.struct(
            "uri", Schema.string().annotate("description",
                "A file: URL on the server (a file, a directory, or ?start=N&end=M for lines of a text file), a data: URL, or a media: ref from a message. Up to 20 MB."),
            // Source metadata does not require reopening the original file.
            "source", opencode.schema.Schema.optional(opencode.schema.Prompt.FileSource),
            "name", opencode.schema.Schema.optional(Schema.string()),
            "description", opencode.schema.Schema.optional(Schema.string()),
            "mention", opencode.schema.Schema.optional(opencode.schema.Prompt.PromptMention))
        .annotate("identifier", "PromptInput.FileAttachment");

    public static final Schema<Rec> SkillAttachment = Schema.struct(
            "id", Skill.ID,
            "mention", opencode.schema.Schema.optional(opencode.schema.Prompt.PromptMention))
        .annotate("identifier", "PromptInput.SkillAttachment");

    public static final Schema<Rec> Prompt = Schema.struct(
            "text", Schema.string(),
            "files", opencode.schema.Schema.optional(Schema.array(FileAttachment)),
            "agents", opencode.schema.Schema.optional(Schema.array(opencode.schema.Prompt.AgentAttachment)),
            "skills", opencode.schema.Schema.optional(Schema.array(SkillAttachment)))
        .annotate("identifier", "PromptInput");
}
