package opencode.util;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Port of util/src/no-timeout-fetch.test.ts. */
class NoTimeoutFetchTest {
  static final CountDownLatch pending = new CountDownLatch(1);
  static HttpServer server;
  static URI base;

  @BeforeAll
  static void start() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", ex -> {
      if (ex.getRequestURI().getPath().equals("/hang")) {
        pending.countDown();
        try {
          Thread.sleep(60_000);
        } catch (InterruptedException ignored) {
        }
        return;
      }
      String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      String header = ex.getRequestHeaders().getFirst("x-test");
      String json = new ObjectMapper().writeValueAsString(
          java.util.Map.of("method", ex.getRequestMethod(), "header", header == null ? "" : header, "body", body));
      byte[] out = json.getBytes(StandardCharsets.UTF_8);
      ex.getResponseHeaders().add("content-type", "application/json");
      ex.sendResponseHeaders(200, out.length);
      ex.getResponseBody().write(out);
      ex.close();
    });
    server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
    server.start();
    base = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
  }

  @AfterAll
  static void stop() {
    server.stop(0);
  }

  @Test
  @DisplayName("preserves the request init")
  void preservesInit() throws Exception {
    HttpRequest request = HttpRequest.newBuilder(base.resolve("/echo"))
        .method("POST", HttpRequest.BodyPublishers.ofString("payload"))
        .header("x-test", "value")
        .build();
    HttpResponse<byte[]> response = NoTimeoutFetch.noTimeoutFetch(request);
    JsonNode json = new ObjectMapper().readTree(response.body());
    assertEquals("POST", json.get("method").asText());
    assertEquals("value", json.get("header").asText());
    assertEquals("payload", json.get("body").asText());
  }

  // The JDK analogue of an AbortSignal for a blocking send is interrupting the calling thread.
  @Test
  @DisplayName("still honours an abort signal")
  void honoursAbort() throws Exception {
    AtomicReference<Throwable> failure = new AtomicReference<>();
    Thread t = new Thread(() -> {
      try {
        NoTimeoutFetch.noTimeoutFetch(base.resolve("/hang"));
      } catch (Throwable e) {
        failure.set(e);
      }
    });
    t.start();
    assertTrue(pending.await(10, TimeUnit.SECONDS));
    t.interrupt();
    t.join(10_000);
    assertInstanceOf(InterruptedException.class, failure.get());
  }
}
