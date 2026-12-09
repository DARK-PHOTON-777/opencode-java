package opencode.core.tool;

import effect4j.Effect;
import effect4j.Eff;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpHeaders;
import java.util.Arrays;
import java.util.function.Supplier;

/** Port of tool/http-body.ts. */
public final class HttpBody {
    private HttpBody() {}

    /** Minimal view of {@code HttpClientResponse}: response headers plus the body stream. */
    public interface Response {
        HttpHeaders headers();

        InputStream stream() throws IOException;
    }

    /**
     * Reads the response body, failing with {@code tooLarge.get()} as soon as the declared content-length or the
     * running size exceeds {@code maximumBytes}. Returns exactly the bytes read.
     */
    public static <E> Effect<byte[], E> collectBoundedResponseBody(
            Response response, long maximumBytes, Supplier<E> tooLarge) {
        return Eff.gen(() -> {
            String contentLength = response.headers().firstValue("content-length").orElse(null);
            Long declaredSize = null;
            if (contentLength != null && !contentLength.isEmpty()) {
                try {
                    long parsed = Long.parseLong(contentLength.trim().replaceFirst("^\\+", ""));
                    if (parsed >= 0) declaredSize = parsed;
                } catch (NumberFormatException e) {
                    declaredSize = null;
                }
            }
            if (declaredSize != null && declaredSize > maximumBytes) throw new Eff.Failed(tooLarge.get());
            long initial = Math.min(maximumBytes, declaredSize != null && declaredSize != 0 ? declaredSize : 64 * 1024);
            byte[] body = new byte[(int) initial];
            int size = 0;
            try (InputStream in = response.stream()) {
                byte[] chunk = new byte[16 * 1024];
                int n;
                while ((n = in.read(chunk)) != -1) {
                    if (n == 0) continue;
                    if (size + n > maximumBytes) throw new Eff.Failed(tooLarge.get());
                    if (size + n > body.length) {
                        long grown = Math.min(maximumBytes, Math.max(size + n, (long) body.length * 2));
                        body = Arrays.copyOf(body, (int) grown);
                    }
                    System.arraycopy(chunk, 0, body, size, n);
                    size += n;
                }
            }
            return Arrays.copyOf(body, size);
        });
    }
}
