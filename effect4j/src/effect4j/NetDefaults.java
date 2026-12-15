package effect4j;

import java.util.Locale;
import java.util.Properties;

/**
 * JVM network defaults so the CLI behaves like the browser on managed (corporate) machines.
 *
 * <p>Both settings are read once by the JDK, on first use of the proxy selector / default SSL context, so
 * {@link #apply()} must run before the first HTTP client is built ({@code Main.main} and {@link JdkHttpClient}
 * both call it; it is idempotent).
 *
 * <ul>
 *   <li>{@code java.net.useSystemProxies=true}: honour the OS proxy settings (Windows/macOS/GNOME). The JDK ignores
 *       them by default and goes direct, which times out when egress is proxy-only.
 *   <li>Windows only: {@code javax.net.ssl.trustStoreType=Windows-ROOT} so certificates trusted by Windows are
 *       trusted by Java. TLS-inspecting proxies (Zscaler etc.) re-sign traffic with a corporate root that is in the
 *       Windows store but not in the JDK's {@code cacerts}, which otherwise fails with PKIX path building errors.
 * </ul>
 *
 * Anything the user set explicitly wins, and {@code -Dopencode.net.defaults=false} (or env
 * {@code OPENCODE_NET_DEFAULTS=false}) turns the whole thing off. Certificate verification is never disabled.
 */
public final class NetDefaults {
    public static final String OPT_OUT_PROPERTY = "opencode.net.defaults";
    public static final String OPT_OUT_ENV = "OPENCODE_NET_DEFAULTS";

    private static boolean applied;

    private NetDefaults() {}

    /** Apply the defaults to the running JVM, once. */
    public static synchronized void apply() {
        if (applied) return;
        applied = true;
        apply(System.getProperties(), System.getProperty("os.name", ""), System.getenv(OPT_OUT_ENV));
    }

    static void apply(Properties props, String osName, String optOutEnv) {
        if ("false".equalsIgnoreCase(props.getProperty(OPT_OUT_PROPERTY)) || "false".equalsIgnoreCase(optOutEnv)) return;

        boolean explicitProxy = props.containsKey("http.proxyHost") || props.containsKey("https.proxyHost")
                || props.containsKey("socksProxyHost");
        if (!explicitProxy) props.putIfAbsent("java.net.useSystemProxies", "true");

        boolean windows = osName.toLowerCase(Locale.ROOT).contains("windows");
        boolean explicitTrust = props.containsKey("javax.net.ssl.trustStore") || props.containsKey("javax.net.ssl.trustStoreType");
        if (windows && !explicitTrust) {
            props.setProperty("javax.net.ssl.trustStoreType", "Windows-ROOT");
            props.setProperty("javax.net.ssl.trustStore", "NONE");
        }
    }
}
