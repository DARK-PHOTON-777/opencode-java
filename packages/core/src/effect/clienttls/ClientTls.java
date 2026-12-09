package opencode.core.effect.clienttls;

import java.net.http.HttpClient;
import java.util.Map;

/** Port of core/src/effect/client-tls/client-tls.ts (type declarations only). */
public final class ClientTls {
    private ClientTls() {}

    /** PEM client certificate and private key, with the passphrase of an encrypted key (passphrase may be null). */
    public record Tls(String cert, String key, String passphrase) {}

    /** The fetch client and request options that present a client certificate on this runtime. */
    public record Sender(HttpClient fetch, Map<String, Object> init) {}
}
