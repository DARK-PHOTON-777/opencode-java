package opencode.core.database;

import effect4j.Layer;
import java.util.Map;
import java.util.Optional;

/**
 * Port of core/src/database/sqlite.node.ts. sqliteLayer is a stub:@effect/sql-sqlite-node (no SQLite JDBC driver in
 * libs/); resultCode is ported.
 */
public final class SqliteNode {
    private SqliteNode() {}

    /** A driver error shaped like node:sqlite's: code "ERR_SQLITE_ERROR" plus SQLite's extended result code. */
    public interface DriverError {
        Object code();

        Object errcode();
    }

    public static Layer<Object> sqliteLayer(Map<String, Object> config) {
        throw new UnsupportedOperationException("stub: @effect/sql-sqlite-node");
    }

    /**
     * node:sqlite has no error class: SQLite failures are an Error marked ERR_SQLITE_ERROR that carries SQLite's
     * extended result code in errcode.
     */
    public static Optional<Integer> resultCode(Object cause) {
        Object code;
        Object errcode;
        if (cause instanceof DriverError d) {
            code = d.code();
            errcode = d.errcode();
        } else if (cause instanceof Map<?, ?> m) {
            code = m.get("code");
            errcode = m.get("errcode");
        } else {
            return Optional.empty();
        }
        if ("ERR_SQLITE_ERROR".equals(code) && errcode instanceof Number n) return Optional.of(n.intValue());
        return Optional.empty();
    }
}
