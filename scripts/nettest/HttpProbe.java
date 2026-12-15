import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.*;
import java.net.*;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/**
 * Network probe for the opencode-java HTTP path. Single file, JDK 21, no dependencies:
 *
 *   java scripts/nettest/HttpProbe.java [--config opencode.json] [--model m] [--only a,b] [--no-stream] [--list]
 *
 * It reads provider.baseUrl / apiKey / model like the real CLI does, then runs the same four requests
 * (liveliness, models, chat, streaming chat) through several HTTP client setups, each in its own JVM
 * (java.net.useSystemProxies and the trust store can only be set at JVM start). Variants are ordered from
 * "exactly what the app does today" to progressively more invasive workarounds, so the first row that goes
 * green tells you the smallest change needed. The API key is never printed.
 */
public class HttpProbe {

    static final String BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36";
    static final String[] TESTS = {"liveliness", "models", "chat", "stream"};

    /** One client setup. tls: default|trustall|winroot. proxy: default|env. stack: httpclient|urlconn. */
    record Variant(String name, String desc, Map<String, String> props, String tls, String proxy,
                   boolean http11, String ua, String stack, String fix) {}

    static final List<Variant> VARIANTS = List.of(
            v("app-default", "exactly what JdkHttpClient does today (HttpClient, default TLS/proxy, HTTP/2)",
                    Map.of(), "default", "default", false, null, "httpclient",
                    "No client change needed; the problem is elsewhere (key, URL, model)."),
            v("app-http11", "app-default forced to HTTP/1.1 (some proxies break h2)",
                    Map.of(), "default", "default", true, null, "httpclient",
                    "JdkHttpClient: HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)."),
            v("sys-proxy", "app-default + -Djava.net.useSystemProxies=true (Windows/IE proxy settings)",
                    Map.of("java.net.useSystemProxies", "true"), "default", "default", false, null, "httpclient",
                    "Launch java with -Djava.net.useSystemProxies=true (add it to scripts/windows/run.ps1 / the opencode launcher)."),
            v("sys-proxy-http11", "system proxies + HTTP/1.1",
                    Map.of("java.net.useSystemProxies", "true"), "default", "default", true, null, "httpclient",
                    "-Djava.net.useSystemProxies=true plus HttpClient.Version.HTTP_1_1."),
            v("env-proxy", "proxy taken from HTTPS_PROXY / HTTP_PROXY env vars",
                    Map.of("jdk.http.auth.tunneling.disabledSchemes", ""), "default", "env", false, null, "httpclient",
                    "JdkHttpClient: read HTTPS_PROXY/HTTP_PROXY and call builder.proxy(ProxySelector.of(...))."),
            v("win-root", "system proxies + Windows certificate store as trust store (corporate CA)",
                    Map.of("java.net.useSystemProxies", "true", "javax.net.ssl.trustStoreType", "Windows-ROOT",
                            "javax.net.ssl.trustStore", "NONE"),
                    "winroot", "default", false, null, "httpclient",
                    "Launch java with -Djavax.net.ssl.trustStoreType=Windows-ROOT -Djavax.net.ssl.trustStore=NONE "
                            + "(+ useSystemProxies). Preferred over trust-all: keeps TLS verification."),
            v("trust-all", "INSECURE diagnostic: accept any certificate, no proxy",
                    Map.of(), "trustall", "default", false, null, "httpclient",
                    "Server cert is rejected by the JVM: it is a TLS-inspection / missing-CA issue, not routing."),
            v("sys-proxy+trust-all", "INSECURE diagnostic: your working example (system proxies + trust-all + custom UA)",
                    Map.of("java.net.useSystemProxies", "true"), "trustall", "default", false, "Java-HttpClient-Test", "httpclient",
                    "Needs both the proxy and the CA fixed: use win-root, or import the corporate CA into a truststore."),
            v("sys-proxy+trust-all+browser-ua", "INSECURE diagnostic: as above with a browser User-Agent",
                    Map.of("java.net.useSystemProxies", "true"), "trustall", "default", false, BROWSER_UA, "httpclient",
                    "The proxy/WAF filters on User-Agent: send a browser-like User-Agent from JdkHttpClient."),
            v("urlconn-sys-proxy", "legacy HttpURLConnection + system proxies (supports NTLM/Negotiate proxy auth)",
                    Map.of("java.net.useSystemProxies", "true", "jdk.http.auth.tunneling.disabledSchemes", ""),
                    "default", "default", false, null, "urlconn",
                    "java.net.http cannot do NTLM/Kerberos proxy auth; JdkHttpClient would need an HttpURLConnection fallback."));

    static Variant v(String n, String d, Map<String, String> p, String tls, String proxy, boolean h11, String ua,
                     String stack, String fix) {
        return new Variant(n, d, p, tls, proxy, h11, ua, stack, fix);
    }

    // ------------------------------------------------------------------ entry

    public static void main(String[] args) throws Exception {
        Map<String, String> o = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (!a.startsWith("--")) continue;
            String k = a.substring(2);
            boolean flag = k.equals("no-stream") || k.equals("list");
            o.put(k, flag ? "true" : (i + 1 < args.length ? args[++i] : ""));
        }
        if (o.containsKey("list")) {
            for (Variant x : VARIANTS) System.out.printf("%-34s %s%n", x.name(), x.desc());
            return;
        }
        if (o.containsKey("child")) {
            child(o.get("child"), o);
            System.exit(0);
        }
        parent(o, args);
    }

    // ------------------------------------------------------------------ config

    record Cfg(String baseUrl, String apiKey, String model, List<String> notes) {}

    static Cfg loadConfig(Map<String, String> o) throws IOException {
        List<String> notes = new ArrayList<>();
        List<Path> files = new ArrayList<>();
        if (o.containsKey("config")) {
            files.add(Path.of(o.get("config")));
        } else {
            Path home = Path.of(System.getProperty("user.home"));
            for (String n : new String[]{"opencode.json", "opencode.jsonc"}) files.add(home.resolve(".config/opencode").resolve(n));
            for (String n : new String[]{"opencode.json", "opencode.jsonc"}) files.add(Path.of(n).toAbsolutePath());
        }
        String base = null, key = null, model = null;
        for (Path f : files) {
            if (!Files.isRegularFile(f)) continue;
            String text = stripComments(Files.readString(f));
            text = substituteEnv(text, notes);
            String block = providerBlock(text);
            if (block == null) { notes.add(f + ": no \"provider\" object"); continue; }
            notes.add("read " + f);
            String b = field(block, "baseUrl"), k = field(block, "apiKey"), m = field(block, "model");
            if (b != null && !b.isBlank()) base = b;
            if (k != null) key = k;
            if (m != null && !m.isBlank()) model = m;
        }
        if (o.get("base-url") != null) base = o.get("base-url");
        if (o.get("model") != null) model = o.get("model");
        String envKey = System.getenv("PROBE_API_KEY");
        if (o.get("api-key") != null) key = o.get("api-key");
        else if (envKey != null && !envKey.isEmpty()) key = envKey;
        return new Cfg(base, key, model, notes);
    }

    static String stripComments(String s) {
        StringBuilder out = new StringBuilder();
        boolean inStr = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inStr) {
                out.append(c);
                if (c == '\\' && i + 1 < s.length()) out.append(s.charAt(++i));
                else if (c == '"') inStr = false;
                continue;
            }
            if (c == '"') { inStr = true; out.append(c); continue; }
            if (c == '/' && i + 1 < s.length() && s.charAt(i + 1) == '/') {
                while (i < s.length() && s.charAt(i) != '\n') i++;
                out.append('\n');
                continue;
            }
            if (c == '/' && i + 1 < s.length() && s.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < s.length() && !(s.charAt(i) == '*' && s.charAt(i + 1) == '/')) i++;
                i++;
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }

    static String substituteEnv(String s, List<String> notes) {
        Matcher m = Pattern.compile("\\{env:([^}]+)}").matcher(s);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String val = System.getenv(m.group(1));
            if (val == null) { notes.add("env var " + m.group(1) + " is NOT set (substituted as empty)"); val = ""; }
            m.appendReplacement(out, Matcher.quoteReplacement(val.replace("\\", "\\\\").replace("\"", "\\\"")));
        }
        m.appendTail(out);
        return out.toString();
    }

    static String providerBlock(String text) {
        Matcher m = Pattern.compile("\"provider\"\\s*:\\s*\\{").matcher(text);
        if (!m.find()) return null;
        int start = m.end() - 1, depth = 0;
        boolean inStr = false;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inStr) { if (c == '\\') i++; else if (c == '"') inStr = false; continue; }
            if (c == '"') inStr = true;
            else if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return text.substring(start, i + 1);
        }
        return null;
    }

    static String field(String block, String name) {
        Matcher m = Pattern.compile("\"" + name + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(block);
        return m.find() ? m.group(1).replace("\\\"", "\"").replace("\\\\", "\\") : null;
    }

    // ------------------------------------------------------------------ parent: spawn one JVM per variant

    record Row(String variant, String test, String status, long ms, String detail) {}

    static void parent(Map<String, String> o, String[] args) throws Exception {
        Cfg cfg = loadConfig(o);
        System.out.println("=== opencode-java HTTP probe ===");
        System.out.println("java    : " + System.getProperty("java.version") + " (" + System.getProperty("java.vendor") + ") on "
                + System.getProperty("os.name"));
        cfg.notes().forEach(n -> System.out.println("config  : " + n));
        if (cfg.baseUrl() == null || cfg.model() == null) {
            System.out.println("ERROR: need provider.baseUrl and provider.model (config file, or --base-url/--model).");
            System.exit(2);
        }
        System.out.println("baseUrl : " + cfg.baseUrl());
        System.out.println("model   : " + cfg.model());
        System.out.println("apiKey  : " + (cfg.apiKey() == null || cfg.apiKey().isEmpty() ? "(none)" : "set, " + cfg.apiKey().length() + " chars"));
        for (String e : new String[]{"HTTPS_PROXY", "HTTP_PROXY", "NO_PROXY", "https_proxy", "http_proxy", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS"}) {
            String val = System.getenv(e);
            if (val != null) System.out.println("env     : " + e + "=" + maskCreds(val));
        }
        System.out.println();

        Set<String> only = o.containsKey("only") ? new HashSet<>(Arrays.asList(o.get("only").split(","))) : null;
        String self = selfPath(o);
        List<Row> rows = new ArrayList<>();
        List<String> info = new ArrayList<>();
        String javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();

        for (Variant va : VARIANTS) {
            if (only != null && !only.contains(va.name())) continue;
            System.out.println(">>> " + va.name() + " - " + va.desc());
            List<String> cmd = new ArrayList<>();
            cmd.add(javaBin);
            va.props().forEach((k, val) -> cmd.add("-D" + k + "=" + val));
            cmd.add(self);
            cmd.add("--child");
            cmd.add(va.name());
            if (o.containsKey("no-stream")) cmd.add("--no-stream");
            if (o.containsKey("prompt")) { cmd.add("--prompt"); cmd.add(o.get("prompt")); }
            ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
            pb.environment().put("PROBE_BASE_URL", cfg.baseUrl());
            pb.environment().put("PROBE_MODEL", cfg.model());
            pb.environment().put("PROBE_API_KEY", cfg.apiKey() == null ? "" : cfg.apiKey());
            Process p = pb.start();
            List<String> lines = new ArrayList<>();
            Thread reader = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String l;
                    while ((l = r.readLine()) != null) synchronized (lines) { lines.add(l); }
                } catch (IOException ignored) { }
            });
            reader.setDaemon(true);
            reader.start();
            if (!p.waitFor(150, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                rows.add(new Row(va.name(), "all", "FAIL", 150_000, "child JVM hung >150s"));
            }
            reader.join(2000);
            synchronized (lines) {
                for (String l : lines) {
                    if (l.startsWith("RESULT|")) {
                        String[] f = l.split("\\|", 6);
                        rows.add(new Row(f[1], f[2], f[3], Long.parseLong(f[4]), f.length > 5 ? f[5] : ""));
                        System.out.printf("    %-10s %-4s %6d ms  %s%n", f[2], f[3], Long.parseLong(f[4]), f.length > 5 ? f[5] : "");
                    } else if (l.startsWith("INFO|")) {
                        String t = l.substring(5);
                        info.add(va.name() + ": " + t);
                        System.out.println("    info: " + t);
                    } else if (!l.isBlank()) {
                        System.out.println("    | " + l);
                    }
                }
            }
            System.out.println();
        }
        report(rows, info, o);
    }

    static String selfPath(Map<String, String> o) {
        if (o.containsKey("self")) return o.get("self");
        String cmd = System.getProperty("sun.java.command", "");
        for (String tok : cmd.split("\\s+")) if (tok.endsWith(".java")) return tok;
        return "HttpProbe.java";
    }

    static String maskCreds(String url) {
        return url.replaceAll("//[^/@]*@", "//***:***@");
    }

    static void report(List<Row> rows, List<String> info, Map<String, String> o) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("=== SUMMARY (OK / FAIL / SKIP) ===\n");
        sb.append(String.format("%-34s %-11s %-7s %-6s %-7s%n", "variant", "liveliness", "models", "chat", "stream"));
        Map<String, Map<String, Row>> by = new LinkedHashMap<>();
        for (Row r : rows) by.computeIfAbsent(r.variant(), k -> new LinkedHashMap<>()).put(r.test(), r);
        String winner = null;
        for (var e : by.entrySet()) {
            Map<String, Row> m = e.getValue();
            StringBuilder line = new StringBuilder(String.format("%-34s", e.getKey()));
            boolean allOk = true, anyOk = false;
            for (String t : TESTS) {
                Row r = m.containsKey(t) ? m.get(t) : m.get("all");
                String s = r == null ? "-" : r.status();
                if (!s.equals("OK") && !s.equals("SKIP")) allOk = false;
                if (s.equals("OK")) anyOk = true;
                line.append(String.format(" %-" + (t.equals("liveliness") ? 11 : t.equals("models") ? 7 : t.equals("chat") ? 6 : 7) + "s", s));
            }
            if (m.get("chat") != null && !m.get("chat").status().equals("OK")) allOk = false;
            if (allOk && anyOk && winner == null) winner = e.getKey();
            sb.append(line).append('\n');
        }
        sb.append("\n=== FIRST FAILURE PER VARIANT ===\n");
        for (var e : by.entrySet()) {
            for (String t : TESTS) {
                Row r = e.getValue().containsKey(t) ? e.getValue().get(t) : e.getValue().get("all");
                if (r != null && r.status().equals("FAIL")) {
                    sb.append(String.format("%-34s %-10s %s%n", e.getKey(), t, r.detail()));
                    break;
                }
            }
        }
        if (!info.isEmpty()) {
            sb.append("\n=== INFO ===\n");
            info.forEach(i -> sb.append(i).append('\n'));
        }
        sb.append("\n=== RECOMMENDATION ===\n");
        Map<String, Variant> byName = new HashMap<>();
        VARIANTS.forEach(x -> byName.put(x.name(), x));
        if (winner != null) {
            sb.append("Least invasive working setup: ").append(winner).append('\n');
            sb.append("  -> ").append(byName.get(winner).fix()).append('\n');
            if (winner.contains("trust-all")) {
                sb.append("  NOTE: that variant disables certificate checking; only use it to learn what is wrong.\n");
                Row w = by.get("win-root") == null ? null : by.get("win-root").get("chat");
                sb.append("  win-root " + (w == null ? "was not run" : w.status().equals("OK") ? "also works: use it instead" : "failed: import your corporate CA into a truststore")).append('\n');
            }
        } else {
            sb.append("No variant passed every test. Look at FIRST FAILURE above:\n");
            sb.append("  - PKIX / certificate errors  -> corporate TLS inspection; JVM lacks the CA (try win-root or keytool -importcert).\n");
            sb.append("  - UnknownHost / timeouts     -> traffic must go through a proxy (sys-proxy / env-proxy) or DNS is filtered.\n");
            sb.append("  - HTTP 407                   -> proxy wants auth; java.net.http cannot do NTLM/Kerberos (see urlconn-sys-proxy).\n");
            sb.append("  - HTTP 403 / HTML body       -> proxy or WAF block page; compare the browser-ua row.\n");
            sb.append("  - HTTP 401 on models/chat    -> reachable, but the API key is wrong or missing.\n");
        }
        String out = sb.toString();
        System.out.println(out);
        Path file = Path.of(o.getOrDefault("out", "http-probe-report.txt"));
        Files.writeString(file, out);
        System.out.println("(report saved to " + file.toAbsolutePath() + "; it contains no API key)");
    }

    // ------------------------------------------------------------------ child: run the four tests for one variant

    static void child(String name, Map<String, String> o) throws Exception {
        Variant va = VARIANTS.stream().filter(x -> x.name().equals(name)).findFirst().orElseThrow();
        String base = System.getenv("PROBE_BASE_URL").replaceAll("/+$", "");
        String key = System.getenv("PROBE_API_KEY");
        String model = System.getenv("PROBE_MODEL");
        String prompt = o.getOrDefault("prompt", "Reply with the single word: pong");
        URI baseUri = URI.create(base);
        String origin = baseUri.getScheme() + "://" + baseUri.getAuthority();

        if (va.tls().equals("winroot") && !System.getProperty("os.name").toLowerCase().contains("windows")) {
            emit(name, "all", "SKIP", 0, "Windows-ROOT trust store only exists on Windows");
            return;
        }
        if (va.proxy().equals("env") && envProxy() == null) {
            emit(name, "all", "SKIP", 0, "HTTPS_PROXY/HTTP_PROXY not set");
            return;
        }
        System.out.println("INFO|proxy for " + baseUri.getHost() + " = " + ProxySelector.getDefault().select(baseUri));

        Map<String, String> auth = new LinkedHashMap<>();
        if (key != null && !key.isEmpty()) auth.put("Authorization", "Bearer " + key);
        Map<String, String> json = new LinkedHashMap<>(auth);
        json.put("Content-Type", "application/json");

        HttpClient client = va.stack().equals("httpclient") ? buildClient(va) : null;
        boolean ok = run(name, "liveliness", () -> send(client, va, "GET", origin + "/health/liveliness", Map.of(), null),
                r -> r.status == 200, r -> "HTTP 200");
        if (!ok) {
            for (String t : new String[]{"models", "chat", "stream"}) emit(name, t, "SKIP", 0, "not reachable");
            return;
        }
        run(name, "models", () -> send(client, va, "GET", base + "/models", auth, null),
                r -> r.status == 200 && r.body.contains(model), r -> "lists model '" + model + "'");
        String chat = "{\"model\":" + q(model) + ",\"max_tokens\":32,\"messages\":[{\"role\":\"user\",\"content\":" + q(prompt) + "}]}";
        run(name, "chat", () -> send(client, va, "POST", base + "/chat/completions", json, chat),
                r -> r.status == 200 && content(r.body) != null, r -> "reply: '" + clip(content(r.body), 60) + "'");
        if (!o.containsKey("no-stream")) {
            String sbody = "{\"model\":" + q(model) + ",\"stream\":true,\"max_tokens\":32,\"messages\":[{\"role\":\"user\",\"content\":" + q(prompt) + "}]}";
            Map<String, String> sh = new LinkedHashMap<>(json);
            sh.put("Accept", "text/event-stream");
            run(name, "stream", () -> send(client, va, "POST", base + "/chat/completions", sh, sbody),
                    r -> r.status == 200 && r.body.contains("data:") && r.body.contains("[DONE]"),
                    r -> r.body.split("data:").length - 1 + " SSE events, reached [DONE]");
        } else {
            emit(name, "stream", "SKIP", 0, "--no-stream");
        }
    }

    interface Call { Res call() throws Exception; }
    interface Check { boolean ok(Res r); }
    interface Say { String say(Res r); }

    static boolean tlsShown;

    static boolean run(String variant, String test, Call call, Check check, Say say) {
        long t0 = System.nanoTime();
        try {
            Res r = CompletableFuture.supplyAsync(() -> {
                try { return call.call(); } catch (Exception e) { throw new CompletionException(e); }
            }).get(60, TimeUnit.SECONDS);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            if (r.tls != null && !tlsShown) { tlsShown = true; System.out.println("INFO|" + r.tls); }
            if (check.ok(r)) {
                emit(variant, test, "OK", ms, say.say(r) + (r.version == null ? "" : " [" + r.version + "]"));
                return true;
            }
            emit(variant, test, "FAIL", ms, "HTTP " + r.status + " " + describeBody(r) + hintForStatus(r));
        } catch (TimeoutException e) {
            emit(variant, test, "FAIL", (System.nanoTime() - t0) / 1_000_000, "timed out after 60s (silently dropped? proxy required?)");
        } catch (Exception e) {
            Throwable c = e instanceof ExecutionException || e instanceof CompletionException ? e.getCause() : e;
            while (c instanceof CompletionException && c.getCause() != null) c = c.getCause();
            emit(variant, test, "FAIL", (System.nanoTime() - t0) / 1_000_000, describe(c));
        }
        return false;
    }

    static void emit(String variant, String test, String status, long ms, String detail) {
        System.out.println("RESULT|" + variant + "|" + test + "|" + status + "|" + ms + "|"
                + detail.replace('\n', ' ').replace('\r', ' ').replace("|", "/"));
        System.out.flush();
    }

    // ------------------------------------------------------------------ HTTP plumbing

    static final class Res {
        int status;
        String body = "";
        String version;
        String tls;
    }

    static HttpClient buildClient(Variant va) throws Exception {
        HttpClient.Builder b = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(15));
        if (va.http11()) b.version(HttpClient.Version.HTTP_1_1);
        if (va.tls().equals("trustall")) {
            TrustManager[] tm = {new X509TrustManager() {
                public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                public void checkClientTrusted(X509Certificate[] c, String a) { }
                public void checkServerTrusted(X509Certificate[] c, String a) { }
            }};
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, tm, new SecureRandom());
            b.sslContext(ctx);
        }
        if (va.proxy().equals("env")) {
            URI p = envProxy();
            b.proxy(ProxySelector.of(new InetSocketAddress(p.getHost(), p.getPort() > 0 ? p.getPort() : 8080)));
            String ui = p.getUserInfo();
            if (ui != null) {
                String[] up = ui.split(":", 2);
                char[] pw = (up.length > 1 ? URLDecoder.decode(up[1], StandardCharsets.UTF_8) : "").toCharArray();
                String user = URLDecoder.decode(up[0], StandardCharsets.UTF_8);
                b.authenticator(new Authenticator() {
                    @Override protected PasswordAuthentication getPasswordAuthentication() {
                        return getRequestorType() == RequestorType.PROXY ? new PasswordAuthentication(user, pw) : null;
                    }
                });
            }
        }
        return b.build();
    }

    static URI envProxy() {
        for (String n : new String[]{"HTTPS_PROXY", "https_proxy", "HTTP_PROXY", "http_proxy"}) {
            String val = System.getenv(n);
            if (val != null && !val.isBlank()) return URI.create(val.contains("://") ? val : "http://" + val);
        }
        return null;
    }

    static Res send(HttpClient client, Variant va, String method, String url, Map<String, String> headers, String body) throws Exception {
        return va.stack().equals("httpclient") ? sendHttpClient(client, va, method, url, headers, body)
                : sendUrlConn(method, url, headers, body);
    }

    static Res sendHttpClient(HttpClient client, Variant va, String method, String url, Map<String, String> headers, String body) throws Exception {
        HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(45))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        headers.forEach(rb::header);
        if (va.ua() != null) rb.header("User-Agent", va.ua());
        HttpResponse<InputStream> resp = client.send(rb.build(), HttpResponse.BodyHandlers.ofInputStream());
        Res r = new Res();
        r.status = resp.statusCode();
        r.version = resp.version().toString();
        try (InputStream in = resp.body()) { r.body = new String(in.readNBytes(256 * 1024), StandardCharsets.UTF_8); }
        if (va.tls().equals("trustall")) {
            Optional<SSLSession> s = resp.sslSession();
            if (s.isPresent()) {
                Certificate[] chain = s.get().getPeerCertificates();
                if (chain.length > 0 && chain[0] instanceof X509Certificate x) {
                    r.tls = "server cert: subject=" + x.getSubjectX500Principal().getName() + " issuer=" + x.getIssuerX500Principal().getName();
                }
            }
        }
        return r;
    }

    static Res sendUrlConn(String method, String url, Map<String, String> headers, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) URI.create(url).toURL().openConnection();
        c.setConnectTimeout(15_000);
        c.setReadTimeout(45_000);
        c.setRequestMethod(method);
        headers.forEach(c::setRequestProperty);
        if (body != null) {
            c.setDoOutput(true);
            try (OutputStream os = c.getOutputStream()) { os.write(body.getBytes(StandardCharsets.UTF_8)); }
        }
        Res r = new Res();
        r.status = c.getResponseCode();
        r.version = "HttpURLConnection";
        InputStream in = r.status >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in != null) try (in) { r.body = new String(in.readNBytes(256 * 1024), StandardCharsets.UTF_8); }
        return r;
    }

    // ------------------------------------------------------------------ result helpers

    static String content(String body) {
        Matcher m = Pattern.compile("\"content\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(body);
        return m.find() ? m.group(1) : null;
    }

    static String describeBody(Res r) {
        String b = r.body == null ? "" : r.body.strip();
        if (b.startsWith("<")) {
            Matcher t = Pattern.compile("<title>(.*?)</title>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(b);
            return "HTML page instead of JSON" + (t.find() ? " (title: " + clip(t.group(1).strip(), 60) + ")" : "");
        }
        return clip(b, 160);
    }

    static String hintForStatus(Res r) {
        return switch (r.status) {
            case 401 -> "  <- reachable, but API key rejected/missing";
            case 407 -> "  <- proxy requires authentication (NTLM/Kerberos is not supported by java.net.http)";
            case 403 -> "  <- blocked by proxy/WAF/Cloudflare Access";
            case 502, 503, 504 -> "  <- gateway reached but upstream (tunnel/litellm/ollama) failed";
            default -> "";
        };
    }

    static String describe(Throwable t) {
        StringBuilder sb = new StringBuilder(t.getClass().getSimpleName());
        if (t.getMessage() != null) sb.append(": ").append(clip(t.getMessage(), 140));
        Throwable root = t;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        if (root != t) sb.append(" | root: ").append(root.getClass().getSimpleName()).append(": ").append(clip(String.valueOf(root.getMessage()), 140));
        String all = sb.toString();
        if (all.contains("PKIX") || all.contains("SSLHandshake") || all.contains("certificate"))
            sb.append("  <- TLS trust problem: corporate TLS inspection / CA missing from the JVM trust store");
        else if (all.contains("UnknownHost"))
            sb.append("  <- DNS failed: a proxy is probably required for this host");
        else if (all.contains("ConnectException") || all.contains("HttpConnectTimeout") || all.contains("timed out"))
            sb.append("  <- cannot connect directly: outbound traffic likely must use a proxy");
        else if (all.contains("header parser received no bytes") || all.contains("EOF") || all.contains("reset"))
            sb.append("  <- connection dropped mid-handshake: proxy/IDS interfering (try HTTP/1.1 or other proxy settings)");
        return sb.toString();
    }

    static String clip(String s, int n) {
        if (s == null) return "";
        s = s.replaceAll("\\s+", " ");
        return s.length() <= n ? s : s.substring(0, n) + "...";
    }

    static String q(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c);
            }
        }
        return sb.append('"').toString();
    }
}
