package opencode.core;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

/**
 * Port of core/test/tool-search-target-environment.test.ts. The case needs the environment layers (a target in another
 * environment is refused while the session's files stay reachable), which are not ported, so it is disabled. The Java
 * search backend has no ripgrep binary to refuse, which is the reason the upstream case exists.
 */
@DisplayName("search tools")
public final class ToolSearchTargetEnvironmentTest {

    @Test
    @Disabled("needs: opencode/packages/core/src/environment/index.ts (environment layers, spawners and the "
            + "core/test/fixture/target-environment.ts fixture)")
    @DisplayName("refuse a target in another environment instead of searching this server's disk")
    void refuseATargetInAnotherEnvironmentInsteadOfSearchingThisServersDisk() {}
}
