package opencode.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ExecuteOutputTest {
    @Test
    @DisplayName("indents a JSON result")
    void indents() {
        var j = "{\n  \"a\": 1,\n  \"b\": [\n    2\n  ]\n}";
        assertEquals(
            new ExecuteOutput.Formatted(Optional.of(j), Optional.empty(), j),
            ExecuteOutput.formatExecuteOutput("{\"a\":1,\"b\":[2]}"));
    }

    @Test
    @DisplayName("indents a JSON result followed by warnings and logs")
    void indentsWithRest() {
        assertEquals(
            new ExecuteOutput.Formatted(
                Optional.of("[\n  \"x\"\n]"),
                Optional.of("Warnings:\n- [unhandled] boom\n\nLogs:\nhi"),
                "[\n  \"x\"\n]\n\nWarnings:\n- [unhandled] boom\n\nLogs:\nhi"),
            ExecuteOutput.formatExecuteOutput("[\"x\"]\n\nWarnings:\n- [unhandled] boom\n\nLogs:\nhi"));
    }

    @Test
    @DisplayName("leaves other results as they are")
    void leaves() {
        assertEquals(
            new ExecuteOutput.Formatted(Optional.empty(), Optional.of("Logs:\nhi"), "exit 0\nok\n\nLogs:\nhi"),
            ExecuteOutput.formatExecuteOutput("exit 0\nok\n\nLogs:\nhi"));
        assertEquals(
            new ExecuteOutput.Formatted(Optional.empty(), Optional.empty(), "{not json"),
            ExecuteOutput.formatExecuteOutput("{not json"));
    }

    @Test
    @DisplayName("keeps output without a result line as it is")
    void keeps() {
        assertEquals("Logs:\nhi", ExecuteOutput.formatExecuteOutput("Logs:\nhi").text());
        assertEquals(
            "Warnings:\n- [unhandled] boom\n\nLogs:\nhi",
            ExecuteOutput.formatExecuteOutput("Warnings:\n- [unhandled] boom\n\nLogs:\nhi").text());
    }
}
