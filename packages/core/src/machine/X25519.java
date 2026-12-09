package opencode.core.machine;

import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.NamedParameterSpec;
import java.security.spec.XECPrivateKeySpec;
import java.security.spec.XECPublicKeySpec;
import javax.crypto.KeyAgreement;

/** Port of machine/x25519.ts: native X25519 via the JDK. */
public final class X25519 {
    private X25519() {}

    private static byte[] reverse(byte[] b) {
        byte[] r = new byte[b.length];
        for (int i = 0; i < b.length; i++) r[i] = b[b.length - 1 - i];
        return r;
    }

    private static PrivateKey privateKeyObject(byte[] key) throws Exception {
        if (key.length != 32) throw new IllegalArgumentException("X25519 private key must be 32 bytes");
        return KeyFactory.getInstance("X25519").generatePrivate(new XECPrivateKeySpec(NamedParameterSpec.X25519, key.clone()));
    }

    private static PublicKey publicKeyObject(byte[] u) throws Exception {
        if (u.length != 32) throw new IllegalArgumentException("X25519 public key must be 32 bytes");
        byte[] c = u.clone();
        c[31] &= 0x7f;
        return KeyFactory.getInstance("X25519")
                .generatePublic(new XECPublicKeySpec(NamedParameterSpec.X25519, new BigInteger(1, reverse(c))));
    }

    private static byte[] agree(byte[] privateKey, byte[] peer) throws Exception {
        KeyAgreement ka = KeyAgreement.getInstance("X25519");
        ka.init(privateKeyObject(privateKey));
        ka.doPhase(publicKeyObject(peer), true);
        return ka.generateSecret();
    }

    public static byte[] derivePublicKey(byte[] privateKey) {
        byte[] base = new byte[32];
        base[0] = 9;
        try {
            return agree(privateKey, base);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Shared secret, or null (undefined upstream) when the runtime rejects the keys. */
    public static byte[] sharedSecret(byte[] privateKey, byte[] peerPublicKey) {
        try {
            return agree(privateKey, peerPublicKey);
        } catch (Exception e) {
            return null;
        }
    }
}
