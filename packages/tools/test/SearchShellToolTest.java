package opencode.tools;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Effect;
import java.nio.file.Files;
import java.nio.file.Path;
import opencode.ai.Tool;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SearchShellToolTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static String run(Tool t, String json) throws Exception {
        return (String) Effect.runSync(t.execute().run(JSON.readTree(json), new Tool.ToolCallContext("1", t.name())));
    }

    @Test
    void grepFindsMatchesSkipsGitAndBinary(@TempDir Path d) throws Exception {
        Files.createDirectories(d.resolve("sub"));
        Files.writeString(d.resolve("a.txt"), "one\nhello world\n");
        Files.writeString(d.resolve("sub/b.java"), "hello\n");
        Files.createDirectories(d.resolve(".git"));
        Files.writeString(d.resolve(".git/c"), "hello\n");
        Files.write(d.resolve("bin.dat"), new byte[] {0, 'h', 'e', 'l', 'l', 'o'});
        String r = run(SearchTool.grep(d), "{\"pattern\":\"hel+o\"}");
        assertThat(r).contains("a.txt:2: hello world").contains("sub/b.java:1: hello")
                .doesNotContain(".git").doesNotContain("bin.dat");
        assertThat(run(SearchTool.grep(d), "{\"pattern\":\"hello\",\"include\":\"*.java\"}"))
                .isEqualTo("sub/b.java:1: hello");
    }

    @Test
    void grepCapsAt200(@TempDir Path d) throws Exception {
        Files.writeString(d.resolve("big.txt"), "x\n".repeat(300));
        String r = run(SearchTool.grep(d), "{\"pattern\":\"x\"}");
        assertThat(r.lines().filter(l -> l.startsWith("big.txt:")).count()).isEqualTo(200);
        assertThat(r).contains("truncated");
    }

    @Test
    void globSorted(@TempDir Path d) throws Exception {
        Files.createDirectories(d.resolve("p/q"));
        Files.writeString(d.resolve("p/q/z.java"), "");
        Files.writeString(d.resolve("p/a.java"), "");
        Files.writeString(d.resolve("p/a.txt"), "");
        assertThat(run(SearchTool.glob(d), "{\"pattern\":\"**/*.java\"}")).isEqualTo("p/a.java\np/q/z.java");
    }

    @Test
    void bashOutputAndExitCode(@TempDir Path d) throws Exception {
        Tool t = ShellTool.tool(d);
        assertThat(run(t, "{\"command\":\"echo hi; pwd\"}")).startsWith("hi\n").contains(d.getFileName().toString());
        assertThat(run(t, "{\"command\":\"echo oops >&2; exit 3\"}")).contains("oops").endsWith("exit code 3");
    }

    @Test
    void bashTimeoutAndTail(@TempDir Path d) throws Exception {
        Tool t = ShellTool.tool(d);
        long s = System.currentTimeMillis();
        assertThat(run(t, "{\"command\":\"echo start; sleep 30\",\"timeoutSeconds\":1}")).contains("timed out");
        assertThat(System.currentTimeMillis() - s).isLessThan(15000);
        String r = run(t, "{\"command\":\"seq 1 20000\"}");
        assertThat(r).contains("truncated").endsWith("20000\n");
        assertThat(r.length()).isLessThan(30200);
    }
}
