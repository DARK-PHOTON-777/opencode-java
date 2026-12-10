package opencode.ai;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Upstream {@code packages/ai/test/api.test.ts}: 10 test call sites, one {@code @Test} each, titles verbatim.
 * Bodies are not translated yet; each case needs the route and provider stack (Api (api.ts)) and is {@code @Disabled}.
 */
@DisplayName("Api")
class ApiTest {
    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("returns a copy that sends to the host it names")
    void case001() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("merges capabilities, compatibility and options over the API's")
    void case002() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("sends the API's query and headers")
    void case003() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("reads an effect base URL when the request is sent and fails on bad settings")
    void case004() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("a spread keeps the parent's codec and changes only what it names")
    void case005() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("framing builds the same HTTP transport")
    void case006() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("streams the function's events")
    void case007() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("sends the function's HTTP through the executor with the caller's middleware")
    void case008() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("compiles with the API's name and the whole request as body")
    void case009() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("fails when the function's stream ends without finishing")
    void case010() {}

}
