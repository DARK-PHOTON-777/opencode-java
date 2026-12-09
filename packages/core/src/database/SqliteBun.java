package opencode.core.database;

/** Port of core/src/database/sqlite.bun.ts. skip: runtime bun (bun:sqlite / @effect/sql-sqlite-bun). */
public final class SqliteBun {
    private SqliteBun() {}

    public static Object sqliteLayer(Object config) {
        throw new UnsupportedOperationException("runtime: bun");
    }

    public static Object resultCode(Object cause) {
        throw new UnsupportedOperationException("runtime: bun");
    }
}
