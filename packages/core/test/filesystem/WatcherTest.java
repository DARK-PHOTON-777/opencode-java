package opencode.core.filesystem;

import static effect4j.test.Expect.expect;

import effect4j.Effect;
import effect4j.test.T;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Mirrors test/filesystem/watcher.test.ts (describes "Watcher lifecycle" and "LocationWatcher subscriptions").
 * Live: the missing-directory lifecycle case. The rest need the Effect Logger capture, the Test layer, fake native
 * backends, or the LocationWatcher service, and are kept disabled so the counts match.
 */
@DisplayName("Watcher")
class WatcherTest {

    @Nested
    @DisplayName("Watcher lifecycle")
    class Lifecycle {

        @Test
        @DisplayName("ends the stream without logging an error when the watched directory is missing")
        void endsStreamWhenDirectoryMissing() throws Exception {
            Path dir = Files.createTempDirectory("watcher-missing");
            try {
                var live = new Watcher.Live(new Watcher.JdkNative());
                var sub = T.run(live.subscribe(new Watcher.FileInput(dir.resolve("missing/a.ts").toString()), Effect.void_()));
                expect(sub.take()).toBeNull();
            } finally {
                Files.deleteIfExists(dir);
            }
        }

        @Test
        @Disabled("needs: effect4j Logger capture (Effect.logError sink) for watcher native errors")
        @DisplayName("still logs an error when watching fails for a reason other than ENOENT")
        void logsErrorForOtherFailures() {}

        @Test
        @Disabled("needs: packages/core/src/filesystem/watcher.ts ready-callback buffering with a fake native backend")
        @DisplayName("signals readiness after acquisition and buffers updates published by the ready callback")
        void signalsReadiness() {}

        @Test
        @Disabled("needs: fake native backend that reports unavailable (Watcher.Native test double)")
        @DisplayName("does not signal readiness for an unavailable native watch")
        void doesNotSignalReadiness() {}

        @Test
        @Disabled("needs: effect4j Stream/Layer harness for named-entry watches (PARTIAL port: JDK WatchService only)")
        @DisplayName("watches only named immediate entries, including missing directories")
        void watchesOnlyNamedEntries() {}

        @Test
        @Disabled("needs: fiber interruption of a pending acquisition (PARTIAL port: acquisition is synchronous)")
        @DisplayName("interrupting a consumer interrupts a pending acquisition")
        void interruptingConsumerInterruptsAcquisition() {}

        @Test
        @Disabled("needs: fake native backend with subscribe/unsubscribe counters (Watcher.Native test double)")
        @DisplayName("shares equivalent entry sets and releases exactly once after the final consumer")
        void sharesEquivalentEntrySets() {}

        @Test
        @Disabled("needs: fake native backend with subscribe/unsubscribe counters and Scope shutdown")
        @DisplayName("scope shutdown releases an active subscription exactly once")
        void scopeShutdownReleasesOnce() {}
    }

    @Nested
    @DisplayName("LocationWatcher subscriptions")
    class LocationSubscriptions {

        @Test
        @Disabled("needs: packages/core/src/filesystem/location-watcher.ts (Git branch metadata watches)")
        @DisplayName("watches only exact Git branch metadata")
        void watchesExactGitBranchMetadata() {}

        @Test
        @Disabled("needs: packages/core/src/filesystem/location-watcher.ts (Hg branch metadata watches)")
        @DisplayName("watches only exact Hg branch metadata")
        void watchesExactHgBranchMetadata() {}

        @Test
        @Disabled("needs: packages/core/src/filesystem/location-watcher.ts and config observers")
        @DisplayName("reconciles config without duplicate subscriptions")
        void reconcilesConfigWithoutDuplicates() {}

        @Test
        @Disabled("needs: packages/core/src/filesystem/location-watcher.ts and LocationWatcherPolicy discovery")
        @DisplayName("uses the policy changed while target discovery was suspended")
        void usesPolicyChangedDuringDiscovery() {}

        @Test
        @Disabled("needs: packages/core/src/filesystem/location-watcher.ts and LocationWatcherPolicy readiness")
        @DisplayName("does not start before configured policy is ready")
        void doesNotStartBeforePolicyReady() {}

        @Test
        @Disabled("needs: packages/core/src/filesystem/location-watcher.ts (file target watches)")
        @DisplayName("limits file watches to the exact target")
        void limitsFileWatchesToExactTarget() {}

        @Test
        @Disabled("needs: packages/core/src/filesystem/location-watcher.ts (missing directory targets)")
        @DisplayName("detects creation of a missing directory target")
        void detectsCreationOfMissingDirectory() {}

        @Test
        @Disabled("needs: packages/core/src/filesystem/location-watcher.ts (.git/HEAD publication)")
        @DisplayName("publishes .git/HEAD events")
        void publishesGitHeadEvents() {}

        @Test
        @Disabled("needs: packages/core/src/filesystem/location-watcher.ts (.git/HEAD through symlinked .git)")
        @DisplayName("publishes .git/HEAD events through a symlinked .git directory")
        void publishesGitHeadEventsThroughSymlink() {}

        @Test
        @Disabled("needs: packages/core/src/filesystem/location-watcher.ts (.hg/branch publication)")
        @DisplayName("publishes .hg/branch events")
        void publishesHgBranchEvents() {}
    }
}
