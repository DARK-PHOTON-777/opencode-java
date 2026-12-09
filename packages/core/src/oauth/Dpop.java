package opencode.core.oauth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import effect4j.Schema;
import effect4j.schema.Rec;
import java.math.BigInteger;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPrivateKeySpec;
import java.util.Arrays;
import java.util.Base64;

/**
 * Upstream core/src/oauth/dpop.ts (namespace {@code OauthDPoP}). DPoP (RFC 9449) proofs for OAuth token endpoints that
 * bind refresh tokens to a device key. ES256 is signed in the raw R || S form JOSE requires.
 */
public final class Dpop {
    private Dpop() {}

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Base64.Encoder B64URL = Base64.getUrlEncoder().withoutPadding();

    /** A private P-256 device key as a JWK, stored with the credential it signs for. */
    public static final Schema<Rec> Key = Schema.struct(
            "kty", Schema.literal("EC"),
            "crv", Schema.literal("P-256"),
            "x", Schema.string(),
            "y", Schema.string(),
            "d", Schema.string());

    /** Makes a new device key. */
    public static Rec key() {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"));
            KeyPair pair = g.generateKeyPair();
            ECPublicKey pub = (ECPublicKey) pair.getPublic();
            ECPrivateKey priv = (ECPrivateKey) pair.getPrivate();
            ObjectNode jwk = MAPPER.createObjectNode();
            jwk.put("kty", "EC");
            jwk.put("crv", "P-256");
            jwk.put("x", B64URL.encodeToString(fixed(pub.getW().getAffineX(), 32)));
            jwk.put("y", B64URL.encodeToString(fixed(pub.getW().getAffineY(), 32)));
            jwk.put("d", B64URL.encodeToString(fixed(priv.getS(), 32)));
            return Schema.decodeUnknownSync(Key, jwk);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public record ProofInput(Rec key, String url, String jti, long iat, String nonce) {
        public ProofInput(Rec key, String url, String jti, long iat) {
            this(key, url, jti, iat, null);
        }
    }

    /**
     * Signs a proof for a POST to {@code url}. {@code jti} must be unique per request; {@code iat} is in Unix seconds,
     * and {@code nonce} is the server's latest {@code DPoP-Nonce}.
     */
    public static String proof(ProofInput input) {
        try {
            // Only the public members go in the header.
            ObjectNode jwk = MAPPER.createObjectNode();
            jwk.put("kty", input.key().str("kty"));
            jwk.put("crv", input.key().str("crv"));
            jwk.put("x", input.key().str("x"));
            jwk.put("y", input.key().str("y"));
            URI url = URI.create(input.url());
            int port = url.getPort();
            String origin = url.getScheme() + "://" + url.getHost() + (port == -1 ? "" : ":" + port);
            ObjectNode claims = MAPPER.createObjectNode();
            claims.put("jti", input.jti());
            claims.put("htm", "POST");
            // RFC 9449: the target URI without query or fragment.
            claims.put("htu", origin + (url.getRawPath() == null ? "" : url.getRawPath()));
            claims.put("iat", input.iat());
            if (input.nonce() != null && !input.nonce().isEmpty()) claims.put("nonce", input.nonce());
            ObjectNode header = MAPPER.createObjectNode();
            header.put("typ", "dpop+jwt");
            header.put("alg", "ES256");
            header.set("jwk", jwk);
            String signing = encode(header) + "." + encode(claims);

            AlgorithmParameters ap = AlgorithmParameters.getInstance("EC");
            ap.init(new ECGenParameterSpec("secp256r1"));
            ECParameterSpec params = ap.getParameterSpec(ECParameterSpec.class);
            PrivateKey priv = KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(
                    new BigInteger(1, Base64.getUrlDecoder().decode(input.key().str("d"))), params));
            Signature sig = Signature.getInstance("SHA256withECDSA");
            sig.initSign(priv);
            sig.update(signing.getBytes(StandardCharsets.UTF_8));
            return signing + "." + B64URL.encodeToString(derToRaw(sig.sign()));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static String encode(Object value) throws Exception {
        return B64URL.encodeToString(MAPPER.writeValueAsBytes(value));
    }

    private static byte[] fixed(BigInteger v, int len) {
        byte[] b = v.toByteArray();
        if (b.length == len) return b;
        byte[] out = new byte[len];
        if (b.length > len) System.arraycopy(b, b.length - len, out, 0, len);
        else System.arraycopy(b, 0, out, len - b.length, b.length);
        return out;
    }

    /** Converts a DER ECDSA signature to the raw R || S (64 bytes) form. */
    private static byte[] derToRaw(byte[] der) {
        int i = 3; // 0x30 len 0x02 (len may be single byte for P-256 except 0x81)
        if ((der[1] & 0xff) == 0x81) i = 4;
        int rl = der[i] & 0xff;
        byte[] r = Arrays.copyOfRange(der, i + 1, i + 1 + rl);
        int j = i + 1 + rl + 1;
        int sl = der[j] & 0xff;
        byte[] s = Arrays.copyOfRange(der, j + 1, j + 1 + sl);
        byte[] out = new byte[64];
        copyRight(r, out, 0);
        copyRight(s, out, 32);
        return out;
    }

    private static void copyRight(byte[] src, byte[] dst, int off) {
        int start = Math.max(0, src.length - 32);
        int len = src.length - start;
        System.arraycopy(src, start, dst, off + 32 - len, len);
    }
}
