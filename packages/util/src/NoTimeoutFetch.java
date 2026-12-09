package opencode.util;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

/**
 * Port of util/src/no-timeout-fetch.ts. Bun's fetch aborts after an idle deadline; the JDK HttpClient has no
 * default response deadline, so this sends the request untouched (every option, including any explicit
 * per-request timeout the caller set, is preserved).
 */
public final class NoTimeoutFetch {
  private NoTimeoutFetch() {}

  private static final HttpClient CLIENT = HttpClient.newHttpClient();

  public static HttpResponse<byte[]> noTimeoutFetch(HttpRequest request) throws IOException, InterruptedException {
    return CLIENT.send(request, HttpResponse.BodyHandlers.ofByteArray());
  }

  public static HttpResponse<byte[]> noTimeoutFetch(URI uri) throws IOException, InterruptedException {
    return noTimeoutFetch(HttpRequest.newBuilder(uri).build());
  }
}
