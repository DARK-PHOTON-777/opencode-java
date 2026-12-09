package opencode.core.database;

import effect4j.Cause;
import effect4j.sql.EffectDrizzleQueryError;
import effect4j.sql.SqlError;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Port of core/src/database/storage-failure.ts (namespace StorageFailure). */
public final class StorageFailure {
    private StorageFailure() {}

    // SQLite primary result codes that mean storage itself can't be used, each with a message that doesn't name the
    // database engine. BUSY and LOCKED only surface once a write has already waited out busy_timeout.
    private static final Map<Integer, String> messages = Map.of(
            5, "Storage is in use by another process", // SQLITE_BUSY
            6, "Storage is in use by another process", // SQLITE_LOCKED
            8, "Storage is read-only", // SQLITE_READONLY
            10, "Storage couldn't be read or written", // SQLITE_IOERR
            11, "Storage is damaged", // SQLITE_CORRUPT
            13, "Storage is full", // SQLITE_FULL
            14, "Storage couldn't be opened", // SQLITE_CANTOPEN
            26, "Storage is damaged"); // SQLITE_NOTADB

    /** The readable message for the storage failure that failed an effect, if that is what failed it. */
    public static Optional<String> message(Cause<?> cause) {
        for (SqlError e : sqlErrors(cause)) {
            Optional<String> m = fromSqlError(e);
            if (m.isPresent()) return m;
        }
        return Optional.empty();
    }

    /** The readable message for a SqlError the driver reported as a storage failure. */
    public static Optional<String> fromSqlError(SqlError error) {
        Optional<Integer> code = SqliteNode.resultCode(error.reason().cause());
        // An extended result code (SQLITE_IOERR_WRITE) keeps its primary code in the low byte.
        return code.map(c -> messages.get(c & 0xff));
    }

    // A failed transaction boundary is a SqlError; a failed query is a query error holding the Cause of its SqlError.
    private static List<SqlError> sqlErrors(Cause<?> cause) {
        List<SqlError> out = new ArrayList<>();
        for (Cause.Reason<?> reason : cause.reasons()) {
            if (reason instanceof Cause.Interrupt<?>) continue;
            Object error = reason instanceof Cause.Fail<?> f ? f.error() : ((Cause.Die<?>) reason).defect();
            if (error instanceof SqlError e) out.add(e);
            else if (error instanceof EffectDrizzleQueryError q && q.causeValue() instanceof Cause<?> c) out.addAll(sqlErrors(c));
        }
        return out;
    }
}
