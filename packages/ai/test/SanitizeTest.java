package opencode.ai.utils;

// Port of ai/test/sanitize.test.ts. Case-for-case titles; bodies still need translating (see port/status/m10-ai-05.md).

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

class SanitizeTest {
    @Test
    @Disabled("needs: opencode/packages/ai/src/protocols/openai-chat.ts, route/auth.ts")
    @DisplayName("replaces lone surrogates in nested message text, tool input, and tool output")
    void case001() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/protocols/openai-chat.ts, route/auth.ts")
    @DisplayName("keeps clean requests equal and shares unchanged nested values")
    void case002() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

}
