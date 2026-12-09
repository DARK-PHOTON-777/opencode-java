package opencode.core.effect.websocketconstructor;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Port of effect/websocket-constructor/options.ts. */
public final class Options {
    private Options() {}

    /** Socket.WebSocketConstructorOptions object form. headers/protocols may be null. */
    public record WebSocketConstructorOptions(Map<String, String> headers, List<String> protocols) {}

    /** Socket.WebSocketClientOptions: protocols is a String or List<String> (or null), headers may be null. */
    public record WebSocketClientOptions(Map<String, String> headers, Object protocols) {}

    private static final Pattern SPLIT = Pattern.compile("[\\s,]+");
    private static final Pattern HOST_PORT = Pattern.compile("^(.+?):(\\d+)$");

    private static String environmentValue(Map<String, String> environment, String name) {
        String v = environment.get(name);
        return v != null ? v : environment.get(name.toLowerCase(Locale.ROOT));
    }

    private static String port(URI url) {
        int p = url.getPort();
        String scheme = url.getScheme().toLowerCase(Locale.ROOT);
        int def = switch (scheme) {
            case "ws", "http" -> 80;
            case "wss", "https" -> 443;
            default -> -1;
        };
        return p < 0 || p == def ? "" : Integer.toString(p);
    }

    private static boolean bypassesProxy(URI url, String value) {
        if (value == null || value.isEmpty()) return false;
        String port = port(url);
        if (port.isEmpty()) port = "wss".equalsIgnoreCase(url.getScheme()) ? "443" : "80";
        String hostname = url.getHost().toLowerCase(Locale.ROOT);
        for (String entry : SPLIT.split(value)) {
            if (entry.isEmpty()) continue;
            if (entry.equals("*")) return true;
            Matcher m = HOST_PORT.matcher(entry);
            boolean found = m.find();
            if (found && !m.group(2).isEmpty() && !m.group(2).equals(port)) continue;
            String host = (found ? m.group(1) : entry).toLowerCase(Locale.ROOT);
            if (host.startsWith("*")) host = host.substring(1);
            if (host.startsWith(".") ? hostname.endsWith(host) : hostname.equals(host)) return true;
        }
        return false;
    }

    /** Proxy for a WebSocket URL from the environment, or null (undefined upstream). */
    public static String proxy(String value) {
        return proxy(value, System.getenv());
    }

    public static String proxy(String value, Map<String, String> environment) {
        URI url = URI.create(value);
        if (url.getHost() == null) throw new IllegalArgumentException("Invalid URL: " + value);
        String h = url.getHost();
        if (h.equals("127.0.0.1") || h.equals("localhost") || h.equals("[::1]") || h.equals("::1")) return null;
        if (bypassesProxy(url, environmentValue(environment, "NO_PROXY"))) return null;
        boolean wss = "wss".equalsIgnoreCase(url.getScheme());
        String protocolProxy = wss ? "WSS_PROXY" : "WS_PROXY";
        String standardProxy = wss ? "HTTPS_PROXY" : "HTTP_PROXY";
        String r = environmentValue(environment, protocolProxy);
        if (r == null) r = environmentValue(environment, standardProxy);
        if (r == null) r = environmentValue(environment, "ALL_PROXY");
        return r;
    }

    /** input: null, a String, a List&lt;String&gt;, or WebSocketConstructorOptions. */
    public static WebSocketClientOptions constructorOptions(Object input) {
        if (input instanceof String || input instanceof List<?>) return new WebSocketClientOptions(null, input);
        if (input instanceof WebSocketConstructorOptions o) return new WebSocketClientOptions(o.headers(), o.protocols());
        return new WebSocketClientOptions(null, null);
    }
}
