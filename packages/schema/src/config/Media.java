package opencode.schema.config;

import static opencode.schema.Schema.PositiveInt;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Upstream {@code export * as ConfigMedia from "./media.js"}. */
public final class Media {
    private Media() {}

    public record Image(Boolean auto_resize, Number max_width, Number max_height, Number max_base64_bytes)
        implements Schema.Codec {}

    public static final Schema<Rec> Image = Schema.clazz("Config.Media.Image", Schema.fields(
        "auto_resize", optional(Schema.bool()),
        "max_width", optional(PositiveInt),
        "max_height", optional(PositiveInt),
        "max_base64_bytes", optional(PositiveInt)));

    public record Info(Rec image) implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.clazz("Config.Media", Schema.fields(
        "image", optional(Image)));
}
