package opencode.tools;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Effect;
import effect4j.Exit;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import opencode.ai.Tool;
import opencode.ai.Tool.ToolCallContext;
import opencode.ai.Tool.ToolFailure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WriteEditToolTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    @TempDir Path dir;

    private Exit<Object, ToolFailure> run(Tool t, String json) throws Exception {
        return Effect.runExit(t.execute().run(JSON.readTree(json), new ToolCallContext("1", t.name())));
    }

    private String ok(Tool t, String json) throws Exception {
        var ex = run(t, json);
        assertThat(ex).isInstanceOf(Exit.Success.class);
        return (String) ((Exit.Success<Object, ToolFailure>) ex).value();
    }

    private String err(Tool t, String json) throws Exception {
        var ex = run(t, json);
        assertThat(ex).isInstanceOf(Exit.Failure.class);
        return ((Exit.Failure<Object, ToolFailure>) ex).error().message();
    }

    @Test
    void writeCreatesParentsAndOverwrites() throws Exception {
        var w = WriteTool.tool(dir);
        assertThat(w.name()).isEqualTo("write");
        assertThat(ok(w, "{\"path\":\"a/b/c.txt\",\"content\":\"héllo\"}")).contains("6 bytes");
        assertThat(Files.readAllBytes(dir.resolve("a/b/c.txt"))).isEqualTo("héllo".getBytes(StandardCharsets.UTF_8));
        ok(w, "{\"path\":\"a/b/c.txt\",\"content\":\"x\"}");
        assertThat(Files.readAllBytes(dir.resolve("a/b/c.txt"))).isEqualTo(new byte[] {'x'});
    }

    @Test
    void writeAbsoluteAndMissingArgs() throws Exception {
        var w = WriteTool.tool(dir);
        Path abs = dir.resolve("abs.txt");
        ok(w, JSON.createObjectNode().put("path", abs.toString()).put("content", "z").toString());
        assertThat(Files.readString(abs)).isEqualTo("z");
        assertThat(err(w, "{\"path\":\"q\"}")).contains("content");
    }

    @Test
    void editUnique() throws Exception {
        Files.writeString(dir.resolve("f"), "one two three");
        var e = EditTool.tool(dir);
        assertThat(e.name()).isEqualTo("edit");
        ok(e, "{\"path\":\"f\",\"oldString\":\"two\",\"newString\":\"2\"}");
        assertThat(Files.readAllBytes(dir.resolve("f"))).isEqualTo("one 2 three".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void editNotFoundAndMultiple() throws Exception {
        Files.writeString(dir.resolve("f"), "a a a");
        var e = EditTool.tool(dir);
        assertThat(err(e, "{\"path\":\"f\",\"oldString\":\"zz\",\"newString\":\"y\"}")).contains("not found");
        assertThat(err(e, "{\"path\":\"f\",\"oldString\":\"a\",\"newString\":\"b\"}")).contains("3 matches").contains("replaceAll");
        assertThat(Files.readString(dir.resolve("f"))).isEqualTo("a a a");
        ok(e, "{\"path\":\"f\",\"oldString\":\"a\",\"newString\":\"b\",\"replaceAll\":true}");
        assertThat(Files.readString(dir.resolve("f"))).isEqualTo("b b b");
    }

    @Test
    void editIdenticalIsError() throws Exception {
        Files.writeString(dir.resolve("f"), "a");
        assertThat(err(EditTool.tool(dir), "{\"path\":\"f\",\"oldString\":\"a\",\"newString\":\"a\"}"))
                .contains("identical");
    }

    @Test
    void editEmptyOldStringCreates() throws Exception {
        var e = EditTool.tool(dir);
        ok(e, "{\"path\":\"n/new.txt\",\"oldString\":\"\",\"newString\":\"fresh\"}");
        assertThat(Files.readString(dir.resolve("n/new.txt"))).isEqualTo("fresh");
        Files.writeString(dir.resolve("empty"), "");
        ok(e, "{\"path\":\"empty\",\"oldString\":\"\",\"newString\":\"v\"}");
        assertThat(Files.readString(dir.resolve("empty"))).isEqualTo("v");
        assertThat(err(e, "{\"path\":\"n/new.txt\",\"oldString\":\"\",\"newString\":\"w\"}")).contains("not empty");
        assertThat(Files.readString(dir.resolve("n/new.txt"))).isEqualTo("fresh");
    }

    @Test
    void editMissingFile() throws Exception {
        assertThat(err(EditTool.tool(dir), "{\"path\":\"nope\",\"oldString\":\"a\",\"newString\":\"b\"}"))
                .contains("File not found");
    }
}
