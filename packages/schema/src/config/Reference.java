package opencode.schema.config;

import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Upstream {@code export * as ConfigReference from "./reference.js"}. */
public final class Reference {
    private Reference() {}

    public record Git(String repository, String branch, String description, Boolean hidden) implements Schema.Codec {}

    public static final Schema<Rec> Git = Schema.clazz("Config.Reference.Git", Schema.fields(
        "repository", Schema.string(),
        "branch", optional(Schema.string()),
        "description", optional(Schema.string()),
        "hidden", optional(Schema.bool())));

    public record Local(String path, String description, Boolean hidden) implements Schema.Codec {}

    public static final Schema<Rec> Local = Schema.clazz("Config.Reference.Local", Schema.fields(
        "path", Schema.string(),
        "description", optional(Schema.string()),
        "hidden", optional(Schema.bool())));

    public static final Schema<Object> Entry = Schema.union(Schema.string(), Git, Local);

    public static final Schema<Rec> Info = Schema.record(Schema.string(), Entry);
}
