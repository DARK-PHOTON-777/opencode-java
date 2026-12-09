package opencode.util;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Port of util/src/retry.test.ts. */
class RetryTest {
  @Test
  @DisplayName("client retry > retries transient failures up to the configured attempt count")
  void retriesTransient() throws Exception {
    List<String> failures = new ArrayList<>();
    String value = Retry.retry(() -> {
      failures.add("attempt");
      if (failures.size() < 3) throw new RuntimeException("Failed to fetch");
      return "ready";
    }, Retry.RetryOptions.none().withDelay(0));
    assertEquals("ready", value);
    assertEquals(3, failures.size());
  }

  @Test
  @DisplayName("client retry > retries a real network failure wrapped as the cause of a transport error")
  void retriesRealNetworkFailure() throws Exception {
    List<Throwable> failures = new ArrayList<>();
    try (ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))) {
      Thread acceptor = new Thread(() -> {
        try {
          while (true) {
            Socket s = server.accept();
            // Reset only once the request has arrived.
            s.getInputStream().read();
            s.setSoLinger(true, 0);
            s.close();
          }
        } catch (IOException ignored) {
        }
      });
      acceptor.setDaemon(true);
      acceptor.start();
      HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
      Exception e = assertThrows(Exception.class, () -> Retry.retry(() -> {
        try {
          return client.send(
              HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getLocalPort() + "/api/project")).build(),
              HttpResponse.BodyHandlers.ofString());
        } catch (IOException cause) {
          failures.add(cause);
          throw new RuntimeException("Transport", cause);
        }
      }, Retry.RetryOptions.none().withDelay(0)));
      assertEquals("Transport", e.getMessage());
    }
    assertEquals(3, failures.size());
    // upstream: every cause is a TypeError (fetch failure); the JVM analogue is an IOException
    assertTrue(failures.stream().allMatch(c -> c instanceof IOException));
  }

  @Test
  @DisplayName("client retry > does not retry a transport error whose cause is not transient")
  void noRetryNonTransientCause() {
    List<String> failures = new ArrayList<>();
    Exception e = assertThrows(Exception.class, () -> Retry.retry(() -> {
      failures.add("attempt");
      throw new RuntimeException("Transport", new RuntimeException("invalid response"));
    }));
    assertEquals("Transport", e.getMessage());
    assertEquals(1, failures.size());
  }

  @Test
  @DisplayName("client retry > does not retry other failures")
  void noRetryOther() {
    List<String> failures = new ArrayList<>();
    Exception e = assertThrows(Exception.class, () -> Retry.retry(() -> {
      failures.add("attempt");
      throw new RuntimeException("invalid response");
    }));
    assertEquals("invalid response", e.getMessage());
    assertEquals(1, failures.size());
  }

  @Test
  @DisplayName("client retry > uses a caller-owned retry condition")
  void callerOwned() {
    List<String> failures = new ArrayList<>();
    Exception e = assertThrows(Exception.class, () -> Retry.retry(() -> {
      failures.add("attempt");
      throw new RuntimeException("retry me");
    }, Retry.RetryOptions.none().withAttempts(2).withDelay(0).withRetryIf(x -> true)));
    assertEquals("retry me", e.getMessage());
    assertEquals(2, failures.size());
  }
}
