package opencode.core.plugin;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Port of core/test/plugin/vcs-init.test.ts. Upstream drives PluginPromise.fromPromise(Plugin.define(...)) from
 * {@code @opencode/plugin} against a State of VcsDefinition and calls the registered {@code init(scope, {signal})};
 * the body is not translatable until those modules (and ./host fixture) are ported.
 */
class VcsInitTest {
    @Test
    @Disabled("needs: opencode/packages/plugin (Plugin.define, effect/vcs) + core/src/plugin/promise.ts (PluginPromise) + core/test/plugin/host.ts")
    @DisplayName("Promise VCS initializer reaches the registered provider with its location scope")
    void promiseVcsInitializerReachesProvider() {}
}
