package opencode.core;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** core/test/database-drizzle-transaction.test.ts (4 cases). Bodies need drizzle-orm, bun:sqlite and the SQLite client layer. */
class DatabaseDrizzleTransactionTest {
    @Test
    @Disabled("needs: opencode/packages/core/src/database/drizzle/sqlitecore/effect/session.ts transaction BEGIN + core/src/database/sqlite.bun.ts sqliteLayer")
    @DisplayName("a transaction without a behavior takes the write lock when it begins")
    void aTransactionWithoutABehaviorTakesTheWriteLockWhenItBegins() {}

    @Test
    @Disabled("needs: opencode/packages/core/src/database/drizzle/sqlitecore/effect/session.ts deferred transaction + core/src/database/sqlite.bun.ts sqliteLayer")
    @DisplayName("a deferred transaction lets other connections write while it reads")
    void aDeferredTransactionLetsOtherConnectionsWriteWhileItReads() {}

    @Test
    @Disabled("needs: opencode/packages/core/src/database/drizzle/sqlitecore/effect/session.ts savepoints (client withTransaction) + effect4j Effect.yieldNow")
    @DisplayName("concurrent nested transactions roll back only their own writes")
    void concurrentNestedTransactionsRollBackOnlyTheirOwnWrites() {}

    @Test
    @Disabled("needs: opencode/packages/core/src/database/drizzle/effect-sqlite/session.ts withTransaction interruption + effect4j Fiber.interrupt")
    @DisplayName("interrupting a transaction that waits for the connection does not wait for the holder")
    void interruptingATransactionThatWaitsForTheConnectionDoesNotWaitForTheHolder() {}
}
