package opencode.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import sun.misc.Signal;

/** The CLI end to end against a fake OpenAI-compatible server. */
class MainTest {
    @TempDir Path dir;

    private record Out(int code, String out, String err) {}

    /** One scripted HTTP reply. */
    private record Reply(int status, String body) {}

    private Out run(String stdin, String... args) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(), e = new ByteArrayOutputStream();
        int code = Main.run(args, new ByteArrayInputStream(stdin.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(o, true, StandardCharsets.UTF_8), new PrintStream(e, true, StandardCharsets.UTF_8));
        return new Out(code, o.toString(StandardCharsets.UTF_8), e.toString(StandardCharsets.UTF_8));
    }

    private void cfg(String baseUrl) throws Exception {
        Files.writeString(dir.resolve("opencode.json"),
                "{\"provider\":{\"baseUrl\":\"" + baseUrl + "\",\"model\":\"test-model\"}}");
    }

    private static String sse(String... chunks) {
        StringBuilder sb = new StringBuilder();
        for (String c : chunks) sb.append("data: ").append(c).append("\n\n");
        return sb.append("data: [DONE]\n\n").toString();
    }

    private static String text(String content) {
        return sse("{\"choices\":[{\"delta\":{\"content\":\"" + content + "\"}}]}",
                "{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":9,\"completion_tokens\":3}}");
    }

    /** Serves the scripted replies in order (the last one repeats) and records each request body. */
    private HttpServer server(List<String> requests, Reply... replies) throws IOException {
        AtomicInteger n = new AtomicInteger();
        HttpServer srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        srv.createContext("/v1/chat/completions", ex -> {
            requests.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            Reply r = replies[Math.min(n.getAndIncrement(), replies.length - 1)];
            byte[] b = r.body().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", r.status() == 200 ? "text/event-stream" : "application/json");
            ex.sendResponseHeaders(r.status(), b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        srv.start();
        return srv;
    }

    private static String url(HttpServer srv) {
        return "http://127.0.0.1:" + srv.getAddress().getPort() + "/v1";
    }

    /** Ollama and OpenAI end a stream with a usage-only chunk whose choices list is empty. */
    @Test
    void usageOnlyChunkWithEmptyChoices() throws Exception {
        List<String> requests = new ArrayList<>();
        HttpServer srv = server(requests, new Reply(200, sse(
                "{\"choices\":[{\"delta\":{\"content\":\"hi there\"}}]}",
                "{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}",
                "{\"choices\":[],\"usage\":{\"prompt_tokens\":9,\"completion_tokens\":3}}")));
        try {
            cfg(url(srv));
            Out r = run("", "--dir", dir.toString(), "-p", "hello");
            assertThat(r.err()).doesNotContain("Error").contains("output=3");
            assertThat(r.code()).isZero();
            assertThat(r.out()).contains("hi there");
        } finally {
            srv.stop(0);
        }
    }

    @Test
    void historyKeptAcrossTurnsAndProviderErrorContinues() throws Exception {
        List<String> requests = new ArrayList<>();
        HttpServer srv = server(requests, new Reply(400, "{\"error\":{\"message\":\"boom\"}}"),
                new Reply(200, text("first answer")), new Reply(200, text("second answer")));
        try {
            cfg(url(srv));
            Out r = run("one\ntwo\nthree\n/skills\n/exit\n", "--dir", dir.toString());
            assertThat(r.code()).isZero();
            assertThat(r.err()).contains("boom");
            assertThat(r.out()).contains("first answer").contains("second answer").contains("No skills found.");
            assertThat(requests).hasSize(3);
            assertThat(requests.get(2)).contains("two").contains("first answer").contains("three").contains("\"one\"");
        } finally {
            srv.stop(0);
        }
    }

    /** A step that finished with a tool call and result stays in history when a later step of the turn fails. */
    @Test
    void completedStepsSurviveAFailedTurn() throws Exception {
        List<String> requests = new ArrayList<>();
        HttpServer srv = server(requests,
                new Reply(200, sse("{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c1\",\"function\":"
                        + "{\"name\":\"bash\",\"arguments\":\"{\\\"command\\\":\\\"echo step-one-done\\\"}\"}}]}}]}",
                        "{\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}")),
                new Reply(400, "{\"error\":{\"message\":\"boom\"}}"),
                new Reply(200, text("second answer")));
        try {
            cfg(url(srv));
            Out r = run("first\nsecond\n/exit\n", "--dir", dir.toString());
            assertThat(r.code()).isZero();
            assertThat(r.err()).contains("boom");
            assertThat(requests).hasSize(3);
            assertThat(requests.get(2)).contains("first").contains("echo step-one-done").contains("step-one-done")
                    .contains("second");
        } finally {
            srv.stop(0);
        }
    }

    @Test
    void emptyReplyIsReportedOnStderr() throws Exception {
        List<String> requests = new ArrayList<>();
        HttpServer srv = server(requests, new Reply(200, text("")));
        try {
            cfg(url(srv));
            Out r = run("", "--dir", dir.toString(), "-p", "hi");
            assertThat(r.code()).isZero();
            assertThat(r.err()).contains("(empty reply from model)");
            assertThat(r.out()).doesNotContain("(empty reply");
        } finally {
            srv.stop(0);
        }
    }

    @Test
    void agentsMdFromGlobalConfigAndProjectGoIntoSystemPrompt() throws Exception {
        Path home = dir.resolve("home");
        Path global = Files.createDirectories(home.resolve(".config/opencode")).resolve("AGENTS.md");
        Files.writeString(global, "Global rule: be brief.");
        Files.writeString(dir.resolve("AGENTS.md"), "Project rule: use tabs.");
        List<String> requests = new ArrayList<>();
        HttpServer srv = server(requests, new Reply(200, text("ok")));
        String oldHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
        try {
            cfg(url(srv));
            Out r = run("", "--dir", dir.toString(), "-p", "hello");
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(requests.get(0))
                    .contains("Instructions from: " + global.toAbsolutePath().normalize() + "\\nGlobal rule: be brief.")
                    .contains("Instructions from: " + dir.resolve("AGENTS.md").toAbsolutePath().normalize()
                            + "\\nProject rule: use tabs.");
        } finally {
            System.setProperty("user.home", oldHome);
            srv.stop(0);
        }
    }

    /** Ctrl-C during a turn cancels it, kills the running shell command, and returns to the prompt. */
    @EnabledOnOs({OS.LINUX, OS.MAC})
    @Test
    void ctrlCCancelsRunningShellCommandAndReturnsToPrompt() throws Exception {
        List<String> requests = new ArrayList<>();
        HttpServer srv = server(requests, new Reply(200, sse(
                "{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c1\",\"function\":{\"name\":\"bash\","
                        + "\"arguments\":\"{\\\"command\\\":\\\"echo $$ > pid.txt; sleep 30; echo done\\\"}\"}}]}}]}",
                "{\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}")));
        ByteArrayOutputStream o = new ByteArrayOutputStream(), e = new ByteArrayOutputStream();
        int[] code = {-1};
        try {
            cfg(url(srv));
            Thread t = new Thread(() -> code[0] = Main.run(new String[] {"--dir", dir.toString()},
                    new ByteArrayInputStream("run it\n/exit\n".getBytes(StandardCharsets.UTF_8)),
                    new PrintStream(o, true, StandardCharsets.UTF_8), new PrintStream(e, true, StandardCharsets.UTF_8),
                    true));
            t.start();
            Path pidFile = dir.resolve("pid.txt");
            long deadline = System.nanoTime() + 20_000_000_000L;
            while (!Files.exists(pidFile) && System.nanoTime() < deadline) Thread.sleep(50);
            assertThat(pidFile).exists();
            long pid = Long.parseLong(Files.readString(pidFile).strip());
            Signal.raise(new Signal("INT"));
            t.join(30_000);
            assertThat(t.isAlive()).isFalse();
            assertThat(code[0]).isZero();
            assertThat(e.toString(StandardCharsets.UTF_8)).contains("[cancelled]");
            assertThat(o.toString(StandardCharsets.UTF_8)).contains("> ").doesNotContain("\ndone");
            // The cancelled worker must not carry on with the loop after the prompt has returned.
            Thread.sleep(2_000);
            assertThat(requests).hasSize(1);
            while (ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false) && System.nanoTime() < deadline)
                Thread.sleep(50);
            assertThat(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)).isFalse();
        } finally {
            srv.stop(0);
        }
    }

    @Test
    void skillIsOfferedAndLoadedThroughTheTool() throws Exception {
        Path skill = Files.createDirectories(dir.resolve(".opencode/skills/greet"));
        Files.writeString(skill.resolve("SKILL.md"), "---\nname: greet\ndescription: Says hello\n---\nAhoy there body\n");
        List<String> requests = new ArrayList<>();
        HttpServer srv = server(requests,
                new Reply(200, sse("{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c1\",\"function\":"
                        + "{\"name\":\"skill\",\"arguments\":\"{\\\"name\\\":\\\"greet\\\"}\"}}]}}]}",
                        "{\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}")),
                new Reply(200, text("loaded")));
        try {
            cfg(url(srv));
            Out r = run("", "--dir", dir.toString(), "-p", "greet me");
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(requests.get(0)).contains("<name>greet</name>");
            assertThat(requests.get(1)).contains("Ahoy there body");
            assertThat(r.out()).contains("[tool] skill(").contains("loaded");
        } finally {
            srv.stop(0);
        }
    }

    @Test
    void missingBaseUrlIsClearError() throws Exception {
        Files.writeString(dir.resolve("opencode.json"), "{}");
        Out r = run("", "--dir", dir.toString(), "-p", "x");
        assertThat(r.code()).isEqualTo(2);
        assertThat(r.err()).contains("provider.baseUrl");
    }

    @Test
    void fullStackThroughRealClientAndHttpServer() throws Exception {
        AtomicInteger n = new AtomicInteger();
        HttpServer srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        srv.createContext("/v1/chat/completions", ex -> {
            ex.getRequestBody().readAllBytes();
            String body;
            if (n.getAndIncrement() == 0) {
                body = "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c1\",\"function\":{\"name\":\"write\","
                        + "\"arguments\":\"{\\\"path\\\":\\\"out.txt\\\",\\\"content\\\":\\\"via http\\\"}\"}}]}}]}\n\n"
                        + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}],\"usage\":{\"prompt_tokens\":7,\"completion_tokens\":2}}\n\n"
                        + "data: [DONE]\n\n";
            } else {
                body = "data: {\"choices\":[{\"delta\":{\"content\":\"File \"}}]}\n\n"
                        + "data: {\"choices\":[{\"delta\":{\"content\":\"written.\"}}]}\n\n"
                        + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":9,\"completion_tokens\":3}}\n\n"
                        + "data: [DONE]\n\n";
            }
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/event-stream");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        srv.start();
        try {
            cfg("http://127.0.0.1:" + srv.getAddress().getPort() + "/v1");
            Out r = run("", "--dir", dir.toString(), "-p", "write it");
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(Files.readString(dir.resolve("out.txt"))).isEqualTo("via http");
            assertThat(r.out()).contains("[tool] write(").contains("File written.");
            assertThat(r.err()).contains("input=16").contains("output=5");
        } finally {
            srv.stop(0);
        }
    }

    private static int count(String haystack, String needle) {
        return (haystack.length() - haystack.replace(needle, "").length()) / needle.length();
    }

    private void greetSkill() throws Exception {
        Path skill = Files.createDirectories(dir.resolve(".opencode/skills/greet"));
        Files.writeString(skill.resolve("SKILL.md"), "---\nname: greet\ndescription: Says hello\n---\nAhoy there body\n");
    }

    @Test
    void skillAliasToolIsOffNByDefault() throws Exception {
        greetSkill();
        List<String> requests = new ArrayList<>();
        HttpServer srv = server(requests, new Reply(200, text("ok")));
        try {
            cfg(url(srv));
            Out r = run("", "--dir", dir.toString(), "-p", "hi");
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(requests.get(0)).contains("\"name\":\"skill\"").doesNotContain("\"name\":\"greet\"");
        } finally {
            srv.stop(0);
        }
    }

    @Test
    void skillAliasToolIsOfferedAndReturnsTheSkillBody() throws Exception {
        greetSkill();
        List<String> requests = new ArrayList<>();
        HttpServer srv = server(requests,
                new Reply(200, sse("{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c1\",\"function\":"
                        + "{\"name\":\"greet\",\"arguments\":\"{}\"}}]}}]}",
                        "{\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}")),
                new Reply(200, text("loaded")));
        try {
            Files.writeString(dir.resolve("opencode.json"),
                    "{\"provider\":{\"baseUrl\":\"" + url(srv) + "\",\"model\":\"test-model\"},"
                            + "\"skills\":{\"asTools\":true}}");
            Out r = run("", "--dir", dir.toString(), "-p", "greet me");
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(requests.get(0)).contains("\"name\":\"greet\"").contains("Load the greet skill. Says hello");
            assertThat(requests.get(1)).contains("Ahoy there body");
            assertThat(r.out()).contains("[tool] greet(").contains("loaded");
        } finally {
            srv.stop(0);
        }
    }

    @Test
    void skillAliasCollidingWithBuiltinIsSkippedWithWarning() throws Exception {
        Path read = Files.createDirectories(dir.resolve(".opencode/skills/read"));
        Files.writeString(read.resolve("SKILL.md"), "---\nname: read\ndescription: Shadowing\n---\nbody\n");
        Path bad = Files.createDirectories(dir.resolve(".opencode/skills/bad"));
        Files.writeString(bad.resolve("SKILL.md"), "---\nname: bad.name\ndescription: Dotted\n---\nbody\n");
        List<String> requests = new ArrayList<>();
        HttpServer srv = server(requests, new Reply(200, text("ok")));
        try {
            Files.writeString(dir.resolve("opencode.json"),
                    "{\"provider\":{\"baseUrl\":\"" + url(srv) + "\",\"model\":\"test-model\"},"
                            + "\"skills\":{\"asTools\":true}}");
            Out r = run("", "--dir", dir.toString(), "-p", "hi");
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(r.err()).contains("[skills]").contains("name is already a tool: read")
                    .contains("id must match").contains("bad.name");
            // The built-in read tool is the only tool named read; the skill alias was not added.
            assertThat(count(requests.get(0), "\"name\":\"read\"")).isEqualTo(1);
            assertThat(requests.get(0)).doesNotContain("\"name\":\"bad.name\"");
        } finally {
            srv.stop(0);
        }
    }
}
