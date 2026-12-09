package opencode.schema;

import effect4j.Schema;

/** Upstream `export * as Snapshot from "./snapshot.js"`. */
public final class Snapshot {
    private Snapshot() {}

    /** `Snapshot.ID`: branded string; the type `ID` is a plain String in Java. */
    public static final Schema<String> ID = Schema.string().branded("Snapshot.ID").annotate("identifier", "Snapshot.ID");
}
