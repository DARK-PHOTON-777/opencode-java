package opencode.tools;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Effect;
import effect4j.Exit;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import opencode.ai.Tool;
import opencode.ai.Tool.ToolCallContext;
import opencode.ai.Tool.ToolFailure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReadFilesystemTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    @TempDir Path dir;

    private Exit<Object, ToolFailure> exec(String json) throws Exception {
        Tool t = ReadFilesystem.tool(dir);
        return Effect.runExit(t.execute().run(JSON.readTree(json), new ToolCallContext("1", "read")));
    }

    private String ok(String json) throws Exception {
        return (String) Effect.runSync(ReadFilesystem.tool(dir).execute().run(JSON.readTree(json), new ToolCallContext("1", "read")));
    }

    private String fail(String json) throws Exception {
        var ex = exec(json);
        assertThat(ex).isInstanceOf(Exit.Failure.class);
        return ((ToolFailure) ((Exit.Failure<Object, ToolFailure>) ex).error()).message();
    }

    private void lines(String name, int n) throws Exception {
        Files.writeString(dir.resolve(name),
                IntStream.rangeClosed(1, n).mapToObj(i -> "l" + i).collect(Collectors.joining("\n")) + "\n");
    }

    @Test
    void toolName() {
        assertThat(ReadFilesystem.tool(dir).name()).isEqualTo("read");
    }

    @Test
    void readsSmallFile() throws Exception {
        Files.writeString(dir.resolve("a.txt"), "hello\nworld\n");
        assertThat(ok("{\"path\":\"a.txt\"}")).isEqualTo("1: hello\n2: world\n\n(End of file - 2 lines total)");
    }

    @Test
    void missingFileFails() throws Exception {
        assertThat(fail("{\"path\":\"nope\"}")).isEqualTo("File not found: nope");
    }

    @Test
    void offsetAndLimitWithContinuation() throws Exception {
        lines("f", 10);
        String out = ok("{\"path\":\"f\",\"offset\":3,\"limit\":2}");
        assertThat(out).isEqualTo("3: l3\n4: l4\n\n(next offset: 5)");
    }

    @Test
    void lineCapTruncates() throws Exception {
        lines("big", 2500);
        String out = ok("{\"path\":\"big\"}");
        assertThat(out).contains("2000: l2000\n").doesNotContain("2001:").endsWith("(next offset: 2001)");
    }

    @Test
    void byteCapTruncates() throws Exception {
        String line = "x".repeat(1000);
        Files.writeString(dir.resolve("w"), (line + "\n").repeat(100));
        String out = ok("{\"path\":\"w\"}");
        assertThat(out).contains("(next offset: ").doesNotContain("100: ");
    }

    @Test
    void negativeOffsetReadsFromEnd() throws Exception {
        lines("f", 10);
        assertThat(ok("{\"path\":\"f\",\"offset\":-3}")).isEqualTo("8: l8\n9: l9\n10: l10\n\n(End of file - 10 lines total)");
    }

    @Test
    void offsetPastEndTails() throws Exception {
        lines("f", 5);
        assertThat(ok("{\"path\":\"f\",\"offset\":99,\"limit\":2}")).startsWith("4: l4\n5: l5\n");
    }

    @Test
    void oversizedLineExcerpt() throws Exception {
        Files.writeString(dir.resolve("o"), "a".repeat(60_000) + "\nnext\n");
        String out = ok("{\"path\":\"o\"}");
        assertThat(out).startsWith("1: " + "a".repeat(2000) + "\n").contains("showing only its first 2000").endsWith("(next offset: 2)");
        assertThat(ok("{\"path\":\"o\",\"offset\":2}")).startsWith("2: next");
    }

    @Test
    void oversizedLineAfterNormalLinesDefersToNextPage() throws Exception {
        Files.writeString(dir.resolve("o"), "short\n" + "a".repeat(60_000) + "\n");
        assertThat(ok("{\"path\":\"o\"}")).isEqualTo("1: short\n\n(next offset: 2)");
    }

    @Test
    void binaryFileFails() throws Exception {
        Files.write(dir.resolve("b.bin"), new byte[] {1, 2, 0, 3});
        assertThat(fail("{\"path\":\"b.bin\"}")).isEqualTo("Cannot read binary file: b.bin");
    }

    @Test
    void directoryListingSorted() throws Exception {
        Files.createDirectory(dir.resolve("zdir"));
        Files.createDirectory(dir.resolve("adir"));
        Files.writeString(dir.resolve("b.txt"), "");
        Files.writeString(dir.resolve("A.txt"), "");
        assertThat(ok("{\"path\":\".\"}")).isEqualTo("adir/\nzdir/\nA.txt\nb.txt\n\n(End of directory - 4 entries total)");
    }

    @Test
    void directoryPaging() throws Exception {
        for (int i = 0; i < 5; i++) Files.writeString(dir.resolve("f" + i), "");
        assertThat(ok("{\"path\":\".\",\"offset\":2,\"limit\":2}")).isEqualTo("f1\nf2\n\n(next offset: 4)");
        assertThat(fail("{\"path\":\".\",\"offset\":-1}")).contains("negative offset only works for files");
    }

    @Test
    void absolutePathAllowed() throws Exception {
        Path f = Files.writeString(dir.resolve("abs"), "x");
        assertThat(ok("{\"path\":\"" + f + "\"}")).startsWith("1: x");
    }
}
