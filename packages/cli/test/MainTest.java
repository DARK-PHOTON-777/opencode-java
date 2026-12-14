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
import org.junit.jupiter.api.io.TempDir;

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
            assertThat(requests.get(2)).contains("two").contains("first answer").contains("three").doesNotContain("\"one\"");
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
}
