package opencode.core.session;

import static effect4j.test.Expect.*;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SessionSystemPromptTest {
    @Test
    @DisplayName("renders the default system prompt instructions")
    void rendersDefault() {
        String prompt = SystemPrompt.make(List.of("edit", "read", "shell"));
        expect(prompt).not.toContain("${OPENCODE_TOOL_GUIDANCE}");
        expect(prompt).toContain("Use the edit tool for targeted changes to existing text files");
    }
}
