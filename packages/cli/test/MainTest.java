package opencode.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import effect4j.Effect;
import effect4j.provider.ChatTypes.Finish;
import effect4j.provider.ChatTypes.TextDelta;
import effect4j.provider.ChatTypes.ToolCall;
import effect4j.provider.ChatTypes.ToolCallComplete;
import effect4j.provider.ChatTypes.Usage;
import effect4j.provider.ProviderError;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import opencode.ai.Loop;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MainTest {
    @TempDir Path dir;

    private record Out(int code, String out, String err) {}

    private Out run(String stdin, Loop.ChatModel m, String... args) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(), e = new ByteArrayOutputStream();
        int code = Main.run(args, new ByteArrayInputStream(stdin.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(o, true, StandardCharsets.UTF_8), new PrintStream(e, true, StandardCharsets.UTF_8), m);
        return new Out(code, o.toString(StandardCharsets.UTF_8), e.toString(StandardCharsets.UTF_8));
    }

    private void cfg(String baseUrl) throws Exception {
        Files.writeString(dir.resolve("opencode.json"),
                "{\"provider\":{\"baseUrl\":\"" + baseUrl + "\",\"model\":\"test-model\"}}");
    }

    @Test
    void scriptedModelWritesFileInRepl() throws Exception {
        cfg("http://unused");
        AtomicInteger n = new AtomicInteger();
        List<Integer> sizes = new ArrayList<>();
        Loop.ChatModel model = (req, on) -> {
            sizes.add(req.messages().size());
            if (n.getAndIncrement() == 0) {
                on.accept(new ToolCallComplete(new ToolCall("c1", "write", "{\"path\":\"a.txt\",\"content\":\"hello\"}")));
                return Effect.succeed(new Finish("tool-calls", new Usage(10, 2)));
            }
            on.accept(new TextDelta("All "));
            on.accept(new TextDelta("done."));
            return Effect.succeed(new Finish("stop", new Usage(5, 3)));
        };
        Out r = run("make a file\n/skills\n/exit\n", model, "--dir", dir.toString());
        assertThat(r.code()).isZero();
        assertThat(Files.readString(dir.resolve("a.txt"))).isEqualTo("hello");
        assertThat(r.out()).contains("[tool] write(").contains("All done.").contains("No skills found.");
        assertThat(r.err()).contains("[usage]");
    }

    @Test
    void historyKeptAcrossTurnsAndProviderErrorContinues() throws Exception {
        cfg("http://unused");
        List<Integer> sizes = new ArrayList<>();
        AtomicInteger n = new AtomicInteger();
        Loop.ChatModel model = (req, on) -> {
            sizes.add(req.messages().size());
            if (n.getAndIncrement() == 0) return Effect.fail(new ProviderError("Http", "boom", 500));
            on.accept(new TextDelta("ok"));
            return Effect.succeed(new Finish("stop", new Usage(1, 1)));
        };
        Out r = run("one\ntwo\nthree\n", model, "--dir", dir.toString());
        assertThat(r.err()).contains("boom");
        assertThat(sizes).containsExactly(2, 2, 4); // system+user; failed turn not kept; then + user/assistant
        assertThat(run("", model, "--dir", dir.toString(), "-p", "x").code()).isZero();
        Loop.ChatModel bad = (req, on) -> Effect.fail(new ProviderError("Http", "bad", 400));
        assertThat(run("", bad, "--dir", dir.toString(), "-p", "x").code()).isEqualTo(1);
    }

    @Test
    void missingBaseUrlIsClearError() throws Exception {
        Files.writeString(dir.resolve("opencode.json"), "{}");
        Out r = run("", null, "--dir", dir.toString(), "-p", "x");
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
            Out r = run("", null, "--dir", dir.toString(), "-p", "write it");
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(Files.readString(dir.resolve("out.txt"))).isEqualTo("via http");
            assertThat(r.out()).contains("[tool] write(").contains("File written.");
            assertThat(r.err()).contains("prompt=16").contains("completion=5");
        } finally {
            srv.stop(0);
        }
    }
}
