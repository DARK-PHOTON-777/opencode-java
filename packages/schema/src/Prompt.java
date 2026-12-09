package opencode.schema;

import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Check;
import effect4j.schema.Rec;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.regex.Pattern;

/**
 * Upstream {@code schema/src/prompt.ts} (no namespace export). {@code FileAttachment.create} ->
 * {@link #FileAttachment_create}, {@code Prompt.equivalence} -> {@link #Prompt_equivalence},
 * {@code Prompt.fromUserMessage} -> {@link #Prompt_fromUserMessage}.
 */
public final class Prompt {
    private Prompt() {}

    /** {@code PromptMention}. */
    public record PromptMention(Number start, Number end, String text) implements Schema.Codec {}

    public static final Schema<Rec> PromptMention = Schema.struct(
            "start", Schema.finite(),
            "end", Schema.finite(),
            "text", Schema.string())
        .annotate("identifier", "Prompt.Mention");

    public static final Schema<Object> FileSource = Schema.<Object>union(
            Schema.struct("type", Schema.literal("inline")),
            Schema.struct("type", Schema.literal("uri"), "uri", Schema.string()))
        .pipe(Schema.toTaggedUnion("type"))
        .annotate("identifier", "Prompt.FileSource");

    private static final Pattern BASE64_LINEAR = Pattern.compile("^[A-Za-z0-9+/]*={0,2}$");
    private static final Pattern BASE64_CANONICAL =
        Pattern.compile("^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$");

    // The canonical pattern backtracks on large inputs, so it only supplies metadata (OpenAPI, errors) while an equivalent linear check runs.
    public static final Schema<String> Base64 = Schema.string().check(Schema.makeFilter(
            value -> {
                String s = (String) value;
                if (s.length() % 4 == 0 && BASE64_LINEAR.matcher(s).find()) return true;
                return Schema.isPattern(BASE64_CANONICAL).run().apply(s);
            },
            Map.of("pattern", BASE64_CANONICAL.pattern())))
        .annotate("identifier", "Prompt.Base64");

    /** {@code FileAttachment}: name/description/mention may be null; source is a decoded {@link #FileSource} Rec. */
    public record FileAttachment(String data, String mime, Rec source, String name, String description,
        PromptMention mention) implements Schema.Codec {}

    public static final Schema<Rec> FileAttachment = Schema.struct(
            "data", Base64,
            "mime", Schema.string(),
            "source", FileSource,
            "name", optional(Schema.string()),
            "description", optional(Schema.string()),
            "mention", optional(PromptMention))
        .annotate("identifier", "Prompt.FileAttachment");

    /** Null-valued entries are dropped (upstream passes {@code undefined}). */
    private static Map<String, Object> present(Map<String, ?> input, String... keys) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String key : keys) {
            Object value = input.get(key);
            if (value != null) out.put(key, value);
        }
        return out;
    }

    public static Rec FileAttachment_create(Map<String, ?> input) {
        return Schema.decodeUnknownSync(FileAttachment,
            present(input, "data", "mime", "source", "name", "description", "mention"));
    }

    /** {@code media:} and the lowercase hex SHA-256 of a stored blob's bytes. Names no server route. */
    public static final Schema<String> MediaRef = Schema.string()
        .check(Schema.isPattern("^media:[0-9a-f]{64}$"))
        .annotate("identifier", "Prompt.MediaRef");

    private static final Map<String, Schema<?>> fileAttachmentFields = omitData(FileAttachment.fields());

    private static Map<String, Schema<?>> omitData(Map<String, Schema<?>> fields) {
        Map<String, Schema<?>> out = new LinkedHashMap<>(fields);
        out.remove("data");
        return out;
    }

    /**
     * An attachment whose bytes stay on the server, sent to clients that opt in with the experimental {@code experimental-media-uri}
     * capability. Fetch the bytes from {@code GET /api/experimental/media/:hash}.
     */
    public record MediaFileAttachment(String mime, Rec source, String name, String description,
        PromptMention mention, String uri, Number bytes, Number width, Number height) implements Schema.Codec {}

    public static final Schema<Rec> MediaFileAttachment = Schema.struct(Schema.fieldsOf(fileAttachmentFields,
            "uri", MediaRef,
            "bytes", optional(Schema.integer()),
            "width", optional(Schema.integer()),
            "height", optional(Schema.integer())))
        .annotate("identifier", "Prompt.MediaFileAttachment");

    /** {@code FileAttachment | MediaFileAttachment}. */
    public static final Schema<Object> Attachment = Schema.<Object>union(FileAttachment, MediaFileAttachment)
        .annotate("identifier", "Prompt.Attachment");

    /** {@code AgentAttachment}: mention may be null. */
    public record AgentAttachment(String name, PromptMention mention) implements Schema.Codec {}

    public static final Schema<Rec> AgentAttachment = Schema.struct(
            "name", Schema.string(),
            "mention", optional(PromptMention))
        .annotate(Map.of(
            "identifier", "Prompt.AgentAttachment",
            "description",
            "An agent @-mentioned in the prompt, such as @explore, to suggest the model use it. Only the @name in text reaches the model; this records which agent it names and doesn't change the session's own agent."));

    /** {@code SkillAttachment}: text/mention may be null. */
    public record SkillAttachment(String id, String name, String text, PromptMention mention)
        implements Schema.Codec {}

    public static final Schema<Rec> SkillAttachment = Schema.struct(
            "id", Skill.ID,
            "name", Skill.Name,
            "text", optional(Schema.string()),
            "mention", optional(PromptMention))
        .annotate("identifier", "Prompt.SkillAttachment");

    /** {@code Prompt}: files/agents/skills may be null. */
    public record PromptData(String text, List<FileAttachment> files, List<AgentAttachment> agents,
        List<SkillAttachment> skills) implements Schema.Codec {}

    public static final Schema<Rec> Prompt = Schema.struct(
            "text", Schema.string(),
            "files", optional(Schema.array(FileAttachment)),
            "agents", optional(Schema.array(AgentAttachment)),
            "skills", optional(Schema.array(SkillAttachment)))
        .annotate("identifier", "Prompt");

    /** {@code Schema.toEquivalence(Prompt)}: structural equality of decoded values. */
    public static final BiPredicate<Rec, Rec> Prompt_equivalence = Objects::equals;

    public static Rec Prompt_fromUserMessage(Map<String, ?> input) {
        return Schema.decodeUnknownSync(Prompt, present(input, "text", "files", "agents", "skills"));
    }
}
