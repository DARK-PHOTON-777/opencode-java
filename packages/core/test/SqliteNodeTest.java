package opencode.core;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** core/test/sqlite-node.test.ts */
class SqliteNodeTest {
    // describe("node sqlite client")
    @Test
    @Disabled("needs: core/src/database/sqlite.node.ts sqliteLayer (@effect/sql-sqlite-node, Bun.build + node child process; no JDBC sqlite driver)")
    @DisplayName("boots migrations, commits drizzle transactions and types constraint and storage errors")
    void bootsMigrations() {}

    // describe("bun sqlite client")
    @Test
    @Disabled("needs: core/src/database/sqlite.bun.ts (runtime: bun) sqliteLayer")
    @DisplayName("types constraint errors and opens read-only")
    void typesConstraintErrors() {}
}
