package opencode.core.oauth;

import effect4j.Deferred;
import effect4j.Effect;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Upstream core/src/oauth/redirect.ts (namespace {@code OauthRedirect}). */
public final class Redirect {
    private Redirect() {}

    /** Query parameters, as {@code URLSearchParams} (first value wins on get). */
    public static final class SearchParams {
        private final Map<String, List<String>> map = new LinkedHashMap<>();

        public SearchParams(String query) {
            if (query == null || query.isEmpty()) return;
            for (String part : query.split("&")) {
                if (part.isEmpty()) continue;
                int eq = part.indexOf('=');
                String k = decode(eq < 0 ? part : part.substring(0, eq));
                String v = eq < 0 ? "" : decode(part.substring(eq + 1));
                map.computeIfAbsent(k, x -> new java.util.ArrayList<>()).add(v);
            }
        }

        private static String decode(String s) {
            try {
                return URLDecoder.decode(s, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                return s;
            }
        }

        public String get(String key) {
            List<String> v = map.get(key);
            return v == null ? null : v.get(0);
        }

        public boolean has(String key) {
            return map.containsKey(key);
        }
    }

    /** Result of {@link #pasted}: either an error from the provider, or the code. */
    public sealed interface Result permits Failure, Success {}

    public record Failure(SearchParams params, String error) implements Result {}

    public record Success(URI url, SearchParams params, String code) implements Result {}

    @FunctionalInterface
    public interface Received<A> {
        A apply(String code, SearchParams params, URI url);
    }

    public record SubmitInput<A>(String state, Deferred<A, Exception> callback, Received<A> received) {}

    /**
     * Builds an automatic sign-in's {@code submit}: reads the redirect URL the user pasted with {@code pasted}, then
     * settles the sign-in's pending {@code callback} as the browser's redirect would.
     */
    public static <A> Function<String, Effect<Void, Exception>> submit(SubmitInput<A> input) {
        return text -> pasted(text, input.state())
                .<Void>flatMap(result -> result instanceof Failure f
                        ? Deferred.<A, Exception, Exception>fail(input.callback(), new Exception(f.error())).asVoid()
                        : Deferred.<A, Exception, Exception>succeed(
                                        input.callback(),
                                        input.received().apply(((Success) result).code(), ((Success) result).params(), ((Success) result).url()))
                                .asVoid());
    }

    /**
     * Reads the redirect URL a user pasted when the browser could not reach this machine's callback server. It must
     * carry the sign-in's {@code state}. A failure here rejects only this paste; an {@code error} the provider put in a
     * valid redirect is returned as a {@link Failure}.
     */
    public static Effect<Result, Exception> pasted(String text, String state) {
        return Effect.<String, Exception>sync(() -> text).flatMap(t -> {
            URI url = parse(t.trim());
            if (url == null) return Effect.<Result, Exception>fail(new Exception("Paste the full URL from the browser's address bar"));
            SearchParams params = new SearchParams(url.getRawQuery());
            if (!java.util.Objects.equals(params.get("state"), state))
                return Effect.<Result, Exception>fail(new Exception("This URL belongs to a different sign-in"));
            String error = params.get("error_description") != null ? params.get("error_description") : params.get("error");
            if (error != null && !error.isEmpty()) return Effect.<Result, Exception>succeed(new Failure(params, error));
            String code = params.get("code");
            if (code == null || code.isEmpty())
                return Effect.<Result, Exception>fail(new Exception("The URL does not contain an authorization code"));
            return Effect.<Result, Exception>succeed(new Success(url, params, code));
        });
    }

    /** {@code URL.parse}: absolute URL or null. */
    private static URI parse(String s) {
        try {
            URI u = new URI(s);
            return u.getScheme() == null ? null : u;
        } catch (Exception e) {
            return null;
        }
    }
}
