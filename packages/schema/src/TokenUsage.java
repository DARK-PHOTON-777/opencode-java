package opencode.schema;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Upstream `export * as TokenUsage from "./token-usage.js"`. */
public final class TokenUsage {
    private TokenUsage() {}

    /** `TokenUsage.Info` type (the schema value is {@link #Info}). */
    public record Info(double input, double output, double reasoning, Cache cache) implements Schema.Codec {
        public static Info fromRec(Rec r) {
            Rec c = r.rec("cache");
            return new Info(r.num("input"), r.num("output"), r.num("reasoning"), new Cache(c.num("read"), c.num("write")));
        }
    }

    public record Cache(double read, double write) implements Schema.Codec {}

    /** `TokenUsage.Info` schema value. */
    public static final Schema<Rec> Info = Schema.struct(
            "input", Schema.finite(),
            "output", Schema.finite(),
            "reasoning", Schema.finite(),
            "cache", Schema.struct("read", Schema.finite(), "write", Schema.finite()))
        .annotate("identifier", "TokenUsage.Info");

    public static double total(Info tokens) {
        return tokens.input() + tokens.output() + tokens.reasoning() + tokens.cache().read() + tokens.cache().write();
    }
}
