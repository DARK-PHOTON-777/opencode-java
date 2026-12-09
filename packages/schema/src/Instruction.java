package opencode.schema;

import effect4j.Schema;
import effect4j.schema.Rec;

/** Upstream {@code export * as Instruction from "./instruction.js"}. */
public final class Instruction {
    private Instruction() {}

    public static final Schema<String> Key = Schema.string()
        .check(Schema.isPattern("^[a-z0-9][a-z0-9._-]*/[a-z0-9][a-z0-9._/-]*$"))
        .branded("Instruction.Key")
        .annotate("identifier", "Instruction.Key");

    public static final Schema<String> Hash = Schema.string()
        .check(Schema.isPattern("^[a-f0-9]{64}$"))
        .branded("Instruction.Hash")
        .annotate("identifier", "Instruction.Hash");

    /** {@code Readonly<Record<string, Hash>>}. */
    public static final Schema<Rec> Values = Schema.record(Key, Hash);

    public static final Schema<Object> Removed = Schema.literal("removed");
    public static final String removed = "removed";

    public static final Schema<Rec> Delta = Schema.record(Schema.string(), Schema.union(Hash, Removed));
}
