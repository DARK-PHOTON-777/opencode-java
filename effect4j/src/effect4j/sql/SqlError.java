package effect4j.sql;

import effect4j.Tagged;

/// Minimal shim of `effect/sql/SqlError`: a SqlError carries a `reason` whose `_tag` names the failure kind
/// (e.g. "UniqueViolation") and whose `cause` is the raw driver error.
public record SqlError(Reason reason) implements Tagged {
    public record Reason(String _tag, Object cause) {}

    @Override
    public String _tag() {
        return "SqlError";
    }

    public static boolean isSqlError(Object u) {
        return u instanceof SqlError;
    }
}
