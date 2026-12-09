package opencode.core.database;

import effect4j.Cause;
import effect4j.sql.EffectDrizzleQueryError;
import effect4j.sql.SqlError;

/** Port of core/src/database/errors.ts (namespace DatabaseErrors). */
public final class Errors {
    private Errors() {}

    /**
     * Whether a query failed on a unique index. Durable Object SQLite throws a plain Error without SQLite codes, so its
     * unique violation is only in the message.
     */
    public static boolean isUniqueViolation(EffectDrizzleQueryError error) {
        Object c = error.causeValue();
        Object sql = c instanceof Cause<?> cause ? squash(cause) : c;
        if (!(sql instanceof SqlError e)) return false;
        if ("UniqueViolation".equals(e.reason()._tag())) return true;
        if (e.reason().cause() instanceof Throwable t && t instanceof Exception) {
            String m = String.valueOf(t.getMessage());
            return m.contains("SQLITE_CONSTRAINT_UNIQUE") || m.contains("UNIQUE constraint failed");
        }
        return false;
    }

    /** Cause.squash that preserves non-Throwable failures (SqlError is a Tagged value). */
    static Object squash(Cause<?> cause) {
        for (Cause.Reason<?> r : cause.reasons()) if (r instanceof Cause.Fail<?> f) return f.error();
        for (Cause.Reason<?> r : cause.reasons()) if (r instanceof Cause.Die<?> d) return d.defect();
        return cause.squash();
    }
}
