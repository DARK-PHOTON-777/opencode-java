package opencode.core.codemode;

import static effect4j.test.Expect.*;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** core/test/codemode-input-blocks.test.ts: CodeModeInputBlocks.explain */
class InputBlocksTest {
    private static final InputBlocks.Ok parsed = parse();
    private static final String hint =
            "Line 5 equals the tag of the input block opened at line 1; if the block ended early before line 5, pick a tag the text doesn't contain.";

    private static InputBlocks.Ok parse() {
        InputBlocks.Parsed p = InputBlocks.parse(String.join("\n", "// @input: script <<'EOF'", "cat <<EOF", "EOF", "echo done", "EOF"));
        if (!(p instanceof InputBlocks.Ok ok)) throw new IllegalStateException("expected the blocks to parse");
        return ok;
    }

    @Test
    @DisplayName("puts the hint before the stack line a syntax error ends with")
    void hintBeforeStackLine() {
        expect(InputBlocks.explain(parsed, new InputBlocks.Diagnostic("ParseError",
                        "SyntaxError: Unexpected token. Code must be plain JavaScript written as a program body.\n    at <program>:4:6",
                        new InputBlocks.Location(4, 6))).message())
                .toBe("SyntaxError: Unexpected token. Code must be plain JavaScript written as a program body. " + hint
                        + "\n    at <program>:4:6");
    }

    @Test
    @DisplayName("appends the hint to a message with no stack line")
    void appendsHint() {
        expect(InputBlocks.explain(parsed, new InputBlocks.Diagnostic("ParseError", "SyntaxError: Unexpected token")).message())
                .toBe("SyntaxError: Unexpected token. " + hint);
    }
}
