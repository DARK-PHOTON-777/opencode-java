package opencode.core.push;

import effect4j.Option;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Upstream namespace {@code PushCrypto}. */
public final class Crypto {
    private Crypto() {}

    public static final String context = "OpenCode mobile notifications v2";

    public record Agreement(String serverKey, String secret) {}

    /** Stand-in for node:crypto {@code ECDH} (prime256v1). */
    public static final class ECDH {
        final KeyPair pair;

        ECDH(KeyPair pair) {
            this.pair = pair;
        }

        /** Uncompressed point, base64 (upstream {@code getPublicKey("base64")}). */
        public String getPublicKey(String encoding) {
            ECPoint w = ((ECPublicKey) pair.getPublic()).getW();
            byte[] out = new byte[65];
            out[0] = 4;
            copy(w.getAffineX(), out, 1);
            copy(w.getAffineY(), out, 33);
            return Base64.getEncoder().encodeToString(out);
        }

        public byte[] computeSecret(byte[] phone) {
            try {
                ECParameterSpec spec = ((ECPublicKey) pair.getPublic()).getParams();
                ECPoint pt = new ECPoint(new BigInteger(1, Arrays.copyOfRange(phone, 1, 33)), new BigInteger(1, Arrays.copyOfRange(phone, 33, 65)));
                var pub = KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(pt, spec));
                KeyAgreement ka = KeyAgreement.getInstance("ECDH");
                ka.init(pair.getPrivate());
                ka.doPhase(pub, true);
                return ka.generateSecret();
            } catch (GeneralSecurityException e) {
                throw new IllegalArgumentException(e);
            }
        }
    }

    private static void copy(BigInteger v, byte[] out, int off) {
        byte[] b = v.toByteArray();
        int start = b.length > 32 ? b.length - 32 : 0;
        int len = b.length - start;
        System.arraycopy(b, start, out, off + 32 - len, len);
    }

    /** Works out the key shared with a phone, or nothing when its public key is not a P-256 point. */
    public static Option<Agreement> agree(ECDH server, String phoneKey, String id) {
        byte[] phone;
        try {
            phone = Base64.getDecoder().decode(phoneKey);
        } catch (IllegalArgumentException e) {
            return Option.none();
        }
        if (!Base64.getEncoder().encodeToString(phone).equals(phoneKey)) return Option.none();
        if (phone.length != 65 || phone[0] != 4) return Option.none();
        byte[] shared;
        // Throws when the bytes are not a point on the curve.
        try {
            shared = server.computeSecret(phone);
        } catch (RuntimeException e) {
            return Option.none();
        }
        byte[] key = hkdf(shared, id.getBytes(StandardCharsets.UTF_8), context.getBytes(StandardCharsets.UTF_8), 32);
        return Option.some(new Agreement(server.getPublicKey("base64"), Base64.getEncoder().encodeToString(key)));
    }

    public static ECDH newServerKey() {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"));
            return new ECDH(g.generateKeyPair());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Encrypts a message for one phone: base64 of nonce, ciphertext and tag. */
    public static String seal(String secret, String id, String plaintext) {
        byte[] nonce = new byte[12];
        new SecureRandom().nextBytes(nonce);
        return seal(secret, id, plaintext, nonce);
    }

    public static String seal(String secret, String id, String plaintext, byte[] nonce) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(Base64.getDecoder().decode(secret), "AES"), new GCMParameterSpec(128, nonce));
            c.updateAAD((context + ":" + id).getBytes(StandardCharsets.UTF_8));
            byte[] ct = c.doFinal(plaintext.getBytes(StandardCharsets.UTF_8)); // ciphertext || tag
            byte[] out = new byte[nonce.length + ct.length];
            System.arraycopy(nonce, 0, out, 0, nonce.length);
            System.arraycopy(ct, 0, out, nonce.length, ct.length);
            return Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException(e);
        }
    }

    private static byte[] hkdf(byte[] ikm, byte[] salt, byte[] info, int length) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(salt.length == 0 ? new byte[32] : salt, "HmacSHA256"));
            byte[] prk = mac.doFinal(ikm);
            mac.init(new SecretKeySpec(prk, "HmacSHA256"));
            byte[] okm = new byte[length];
            byte[] t = new byte[0];
            int pos = 0;
            for (int i = 1; pos < length; i++) {
                mac.update(t);
                mac.update(info);
                mac.update((byte) i);
                t = mac.doFinal();
                int n = Math.min(t.length, length - pos);
                System.arraycopy(t, 0, okm, pos, n);
                pos += n;
            }
            return okm;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
