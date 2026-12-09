package opencode.core;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** core/test/database-drizzle.test.ts (10 cases). Bodies need drizzle-orm's table DSL and @effect/sql-sqlite-bun. */
class DatabaseDrizzleTest {
    @Test
    @Disabled("needs: opencode/packages/core/src/database/drizzle/effect-sqlite/driver.ts (drizzle-orm sqliteTable DSL, SqliteClient layer)")
    @DisplayName("selects rows through Effect-yieldable query builders")
    void selectsRowsThroughEffectYieldableQueryBuilders() {}

    @Test
    @Disabled("needs: opencode/packages/core/src/database/drizzle/effect-sqlite/session.ts (drizzle-orm EffectDrizzleQueryError query/params accessors)")
    @DisplayName("maps query failures with query, redacted params, and cause")
    void mapsQueryFailuresWithQueryRedactedParamsAndCause() {}

    @Test
    @Disabled("needs: effect4j Effect.withTracerEnabled / Tracer shim")
    @DisplayName("suppresses statement spans")
    void suppressesStatementSpans() {}

    @Test
    @Disabled("needs: opencode/packages/core/src/database/drizzle/sqlitecore/effect/session.ts transaction + drizzle-orm sqliteTable DSL")
    @DisplayName("commits successful transactions")
    void commitsSuccessfulTransactions() {}

    @Test
    @Disabled("needs: opencode/packages/core/src/database/drizzle/sqlitecore/effect/session.ts transaction + drizzle-orm sqliteTable DSL")
    @DisplayName("rolls back failed transactions")
    void rollsBackFailedTransactions() {}

    @Test
    @Disabled("needs: opencode/packages/core/src/database/drizzle/sqlitecore/effect/session.ts EffectTransactionRollbackError + drizzle-orm sqliteTable DSL")
    @DisplayName("rolls back explicit transaction rollback")
    void rollsBackExplicitTransactionRollback() {}

    @Test
    @Disabled("needs: core/src/database/sqlite.node.ts / sqlite.bun.ts SQLite client layer (no JDBC sqlite driver in libs/)")
    @DisplayName("preserves failed transaction begin errors")
    void preservesFailedTransactionBeginErrors() {}

    @Test
    @Disabled("needs: opencode/packages/core/src/database/drizzle/sqlitecore/effect/update.ts/insert.ts/delete.ts returning() (drizzle-orm SQL builder)")
    @DisplayName("supports returning and rejects empty update sets")
    void supportsReturningAndRejectsEmptyUpdateSets() {}

    @Test
    @Disabled("needs: opencode/packages/core/src/database/drizzle/sqlitecore/effect/update.ts join callbacks (drizzle-orm SelectionProxyHandler)")
    @DisplayName("supports function-valued update joins with runtime table columns")
    void supportsFunctionValuedUpdateJoinsWithRuntimeTableColumns() {}

    @Test
    @Disabled("needs: opencode/packages/core/src/database/drizzle/sqlitecore/effect/update.ts SQL-valued joins (drizzle-orm SQL builder)")
    @DisplayName("supports SQL-valued update joins")
    void supportsSqlValuedUpdateJoins() {}
}
