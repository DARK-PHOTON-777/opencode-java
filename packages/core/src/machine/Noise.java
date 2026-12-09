package opencode.core.machine;

import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Port of machine/noise.ts (namespace Noise): Noise_XX_25519_AESGCM_SHA256 as the Noise Protocol Framework, revision 34,
 * defines it. Section numbers below refer to https://noiseprotocol.org/noise.html.
 *
 * Bytes are copied on the way in and on the way out: this module never keeps an array its caller holds and never hands
 * out one it keeps.
 */
public final class Noise {
    private Noise() {}

    private static final String PROTOCOL_NAME = "Noise_XX_25519_AESGCM_SHA256";
    private static final int DHLEN = 32;
    private static final int HASHLEN = 32;
    private static final int TAGLEN = 16;
    private static final int MAX_MESSAGE = 65_535;
    private static final BigInteger MAX_NONCE = BigInteger.TWO.pow(64).subtract(BigInteger.ONE);
    private static final byte[] EMPTY = new byte[0];
    // Section 7.5. XX has no pre-messages; the initiator writes messages 1 and 3, the responder message 2.
    private static final String[][] PATTERN = {{"e"}, {"e", "ee", "s", "es"}, {"s", "se"}};
    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * Every failure ends the handshake or cipher it came from: later calls fail with WrongStep. BadKey is a key that is
     * not 32 bytes; BadNonce a restored nonce that is negative or spent.
     */
    public enum Failure { WrongStep, BadMessage, TooLong, BadKey, BadNonce }

    /** effect Result: success or failure carrying a Failure. */
    public sealed interface Result<A> permits Ok, Err {
        default boolean isSuccess() { return this instanceof Ok; }
        default boolean isFailure() { return this instanceof Err; }

        @SuppressWarnings("unchecked")
        default <B> Result<B> map(Function<A, B> f) {
            return this instanceof Ok<A> ok ? new Ok<>(f.apply(ok.value())) : (Result<B>) this;
        }

        @SuppressWarnings("unchecked")
        default <B> Result<B> flatMap(Function<A, Result<B>> f) {
            return this instanceof Ok<A> ok ? f.apply(ok.value()) : (Result<B>) this;
        }

        default A getOrThrow() {
            if (this instanceof Ok<A> ok) return ok.value();
            throw new IllegalStateException("Result failure: " + ((Err<A>) this).failure());
        }

        static <A> Result<A> succeed(A a) { return new Ok<>(a); }
        static <A> Result<A> fail(Failure f) { return new Err<>(f); }
    }

    public record Ok<A>(A value) implements Result<A> {
        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Ok<?> other)) return false;
            if (value instanceof byte[] a && other.value instanceof byte[] b) return Arrays.equals(a, b);
            return java.util.Objects.equals(value, other.value);
        }

        @Override
        public int hashCode() {
            return value instanceof byte[] a ? Arrays.hashCode(a) : java.util.Objects.hashCode(value);
        }
    }

    public record Err<A>(Failure failure) implements Result<A> {}

    private static <A> Result<A> fail(Failure f) { return new Err<>(f); }

    /** The two CipherStates of section 5.2's Split: one for the messages this side sends, one for those it receives. */
    public interface Transport {
        Send send();

        /** Any message but the next one fails: transport messages arrive in order or not at all. */
        Receive receive();

        /** Both CipherStates as they stand, for restoreTransport, or WrongStep once either has failed. */
        Result<TransportSnapshot> snapshot();
    }

    public interface Send {
        Result<byte[]> encrypt(byte[] plaintext);
        void rekey();
    }

    public interface Receive {
        Result<byte[]> decrypt(byte[] ciphertext);
        void rekey();
    }

    /** One CipherState of section 5.1: its key k, and n, the nonce of the next message it encrypts or decrypts. */
    public record CipherStateSnapshot(byte[] key, BigInteger nonce) {}

    public record TransportSnapshot(CipherStateSnapshot send, CipherStateSnapshot receive) {}

    /** Raw 32-byte X25519 keys. */
    public record KeyPair(byte[] publicKey, byte[] privateKey) {}

    /** ephemeral is only for reproducing published test vectors (nullable). */
    public record Options(boolean initiator, byte[] prologue, KeyPair static_, KeyPair ephemeral) {
        public Options(boolean initiator, byte[] prologue, KeyPair static_) {
            this(initiator, prologue, static_, null);
        }
    }

    /** Section 5.3 HandshakeState for one side. */
    public interface Handshake {
        /** Section 5.3 WriteMessage: the next handshake message, carrying payload. */
        Result<byte[]> write(byte[] payload);

        /** Section 5.3 ReadMessage: the payload inside the peer's next handshake message. */
        Result<byte[]> read(byte[] message);

        /** The peer's static public key once read and authenticated, else null. */
        byte[] remoteStatic();

        /** The handshake hash h so far (channel binding of section 11.2 once complete), or null once failed. */
        byte[] hash();

        /** Section 5.2 Split, once. */
        Result<Transport> split();
    }

    /** Section 12.1 GENERATE_KEYPAIR: any 32 random bytes are an X25519 private key. */
    public static KeyPair generateKeyPair() {
        byte[] k = new byte[DHLEN];
        RANDOM.nextBytes(k);
        return derive(k);
    }

    /** The key pair of a raw 32-byte X25519 private key. */
    public static Result<KeyPair> keyPair(byte[] privateKey) {
        return privateKey.length == DHLEN ? Result.succeed(derive(privateKey.clone())) : fail(Failure.BadKey);
    }

    private static final class CipherState {
        byte[] k;
        BigInteger n;
        boolean failed = false;

        CipherState(byte[] initial, BigInteger nonce) {
            this.k = initial;
            this.n = nonce;
        }

        boolean usable() { return !failed && n.compareTo(MAX_NONCE) < 0; }

        boolean hasKey() { return k != null; }

        Result<byte[]> advance(Result<byte[]> result) {
            failed = result.isFailure();
            n = n.add(BigInteger.ONE);
            return result;
        }

        Result<byte[]> encryptWithAd(byte[] ad, byte[] plaintext) {
            if (k == null) return Result.succeed(plaintext.clone());
            if (!usable()) return fail(Failure.WrongStep);
            if (plaintext.length + TAGLEN > MAX_MESSAGE) return advance(fail(Failure.TooLong));
            return advance(Result.succeed(encrypt(k, n, ad, plaintext)));
        }

        Result<byte[]> decryptWithAd(byte[] ad, byte[] ciphertext) {
            if (k == null) return Result.succeed(ciphertext.clone());
            if (!usable()) return fail(Failure.WrongStep);
            if (ciphertext.length > MAX_MESSAGE) return advance(fail(Failure.TooLong));
            return advance(decrypt(k, n, ad, ciphertext));
        }

        /** Section 5.1 Rekey() with section 4.2's default REKEY. n is kept. */
        void rekey() {
            if (k != null) k = Arrays.copyOf(encrypt(k, MAX_NONCE, EMPTY, new byte[32]), 32);
        }

        /** A copy of k with n, or null once failed, spent, or without a key. */
        CipherStateSnapshot state() {
            return k == null || !usable() ? null : new CipherStateSnapshot(k.clone(), n);
        }
    }

    private static CipherState cipherState(byte[] initial) {
        return new CipherState(initial, BigInteger.ZERO);
    }

    /** Section 5.3: an XX HandshakeState for one side, or BadKey when a key in options is not 32 bytes. */
    public static Result<Handshake> handshake(Options options) {
        List<KeyPair> keys = new ArrayList<>();
        keys.add(options.static_());
        if (options.ephemeral() != null) keys.add(options.ephemeral());
        for (KeyPair p : keys) {
            if (p.publicKey().length != DHLEN || p.privateKey().length != DHLEN) return fail(Failure.BadKey);
        }
        return Result.succeed(new HandshakeImpl(options));
    }

    private static final class HandshakeImpl implements Handshake {
        final boolean initiator;
        final KeyPair s;
        final KeyPair e;
        byte[] h = new byte[HASHLEN];
        byte[] ck;
        CipherState cipher = cipherState(null);
        byte[] re;
        byte[] rs;
        int step = 0;
        boolean taken = false;
        boolean failed = false;

        HandshakeImpl(Options options) {
            // Read once: a role or key changed on options later must not reach this handshake.
            initiator = options.initiator();
            s = copyKeyPair(options.static_());
            e = options.ephemeral() != null ? copyKeyPair(options.ephemeral()) : generateKeyPair();
            // Section 5.2 InitializeSymmetric: the name fits in HASHLEN, so h is the name padded with zeros.
            byte[] name = PROTOCOL_NAME.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            System.arraycopy(name, 0, h, 0, name.length);
            ck = h;
            mixHash(options.prologue());
        }

        void mixHash(byte[] data) {
            MessageDigest md = sha256();
            md.update(h);
            md.update(data);
            h = md.digest();
        }

        void mixKey(byte[] inputKeyMaterial) {
            byte[][] out = hkdf(ck, inputKeyMaterial);
            ck = out[0];
            cipher = cipherState(out[1]);
        }

        Result<byte[]> encryptAndHash(byte[] plaintext) {
            return cipher.encryptWithAd(h, plaintext).map(ct -> {
                mixHash(ct);
                return ct;
            });
        }

        Result<byte[]> decryptAndHash(byte[] ciphertext) {
            return cipher.decryptWithAd(h, ciphertext).map(pt -> {
                mixHash(ciphertext);
                return pt;
            });
        }

        // Section 7: in "es" the first letter is the initiator's key and the second the responder's.
        Result<Void> mixDh(String token) {
            char local = initiator ? token.charAt(0) : token.charAt(1);
            char remote = initiator ? token.charAt(1) : token.charAt(0);
            byte[] remoteKey = remote == 'e' ? re : rs;
            if (remoteKey == null) return fail(Failure.BadMessage);
            return dh(local == 'e' ? e : s, remoteKey).map(shared -> {
                mixKey(shared);
                return null;
            });
        }

        boolean turn(boolean writing) {
            return !failed && step < PATTERN.length && (step % 2 == 0) == (initiator == writing);
        }

        <A> Result<A> guard(Result<A> result) {
            if (result.isFailure()) failed = true;
            return result;
        }

        @Override
        public Result<byte[]> write(byte[] payload) {
            return guard(doWrite(payload));
        }

        private Result<byte[]> doWrite(byte[] payload) {
            if (!turn(true)) return fail(Failure.WrongStep);
            List<byte[]> parts = new ArrayList<>();
            for (String token : PATTERN[step]) {
                if (token.equals("e")) {
                    parts.add(e.publicKey());
                    mixHash(e.publicKey());
                    continue;
                }
                if (token.equals("s")) {
                    Result<byte[]> r = encryptAndHash(s.publicKey());
                    if (r instanceof Err<byte[]> err) return fail(err.failure());
                    parts.add(r.getOrThrow());
                    continue;
                }
                Result<Void> r = mixDh(token);
                if (r instanceof Err<Void> err) return fail(err.failure());
            }
            Result<byte[]> last = encryptAndHash(payload);
            if (last instanceof Err<byte[]> err) return fail(err.failure());
            parts.add(last.getOrThrow());
            byte[] message = concat(parts);
            if (message.length > MAX_MESSAGE) return fail(Failure.TooLong);
            step++;
            return Result.succeed(message);
        }

        @Override
        public Result<byte[]> read(byte[] message) {
            return guard(doRead(message));
        }

        private Result<byte[]> doRead(byte[] message) {
            if (!turn(false)) return fail(Failure.WrongStep);
            if (message.length > MAX_MESSAGE) return fail(Failure.TooLong);
            int offset = 0;
            for (String token : PATTERN[step]) {
                if (token.equals("e")) {
                    if (message.length - offset < DHLEN) return fail(Failure.BadMessage);
                    re = Arrays.copyOfRange(message, offset, offset + DHLEN);
                    offset += DHLEN;
                    mixHash(re);
                    continue;
                }
                if (token.equals("s")) {
                    int length = DHLEN + (cipher.hasKey() ? TAGLEN : 0);
                    if (message.length - offset < length) return fail(Failure.BadMessage);
                    Result<byte[]> r = decryptAndHash(Arrays.copyOfRange(message, offset, offset + length));
                    if (r instanceof Err<byte[]> err) return fail(err.failure());
                    rs = r.getOrThrow();
                    offset += length;
                    continue;
                }
                Result<Void> r = mixDh(token);
                if (r instanceof Err<Void> err) return fail(err.failure());
            }
            Result<byte[]> payload = decryptAndHash(Arrays.copyOfRange(message, offset, message.length));
            if (payload.isFailure()) return payload;
            step++;
            return payload;
        }

        @Override
        public byte[] remoteStatic() {
            return failed || rs == null ? null : rs.clone();
        }

        @Override
        public byte[] hash() {
            return failed ? null : h.clone();
        }

        @Override
        public Result<Transport> split() {
            if (failed || taken || step < PATTERN.length) return guard(fail(Failure.WrongStep));
            taken = true;
            byte[][] out = hkdf(ck, EMPTY);
            return Result.succeed(transport(
                    cipherState(initiator ? out[0] : out[1]), cipherState(initiator ? out[1] : out[0])));
        }
    }

    /**
     * The transport a snapshot was taken of, carrying on from its nonces. BadKey when a key is not 32 bytes, BadNonce when
     * a nonce is negative or spent.
     */
    public static Result<Transport> restoreTransport(TransportSnapshot snapshot) {
        List<CipherStateSnapshot> states = List.of(snapshot.send(), snapshot.receive());
        for (CipherStateSnapshot st : states) if (st.key().length != DHLEN) return fail(Failure.BadKey);
        for (CipherStateSnapshot st : states) {
            if (st.nonce().signum() < 0 || st.nonce().compareTo(MAX_NONCE) >= 0) return fail(Failure.BadNonce);
        }
        return Result.succeed(transport(
                new CipherState(snapshot.send().key().clone(), snapshot.send().nonce()),
                new CipherState(snapshot.receive().key().clone(), snapshot.receive().nonce())));
    }

    private static Transport transport(CipherState send, CipherState receive) {
        Send s = new Send() {
            public Result<byte[]> encrypt(byte[] plaintext) { return send.encryptWithAd(EMPTY, plaintext); }
            public void rekey() { send.rekey(); }
        };
        Receive r = new Receive() {
            public Result<byte[]> decrypt(byte[] ciphertext) { return receive.decryptWithAd(EMPTY, ciphertext); }
            public void rekey() { receive.rekey(); }
        };
        return new Transport() {
            public Send send() { return s; }
            public Receive receive() { return r; }
            public Result<TransportSnapshot> snapshot() {
                CipherStateSnapshot sending = send.state();
                CipherStateSnapshot receiving = receive.state();
                return sending != null && receiving != null
                        ? Result.succeed(new TransportSnapshot(sending, receiving))
                        : fail(Failure.WrongStep);
            }
        };
    }

    /** Section 12.1 DH. Refuses both runtime rejections and all-zero low-order outputs. */
    private static Result<byte[]> dh(KeyPair keyPair, byte[] publicKey) {
        byte[] shared = X25519.sharedSecret(keyPair.privateKey(), publicKey);
        if (shared == null) return fail(Failure.BadMessage);
        // OR every byte rather than stop at the first non-zero one, so the time taken says nothing about the secret.
        int bits = 0;
        for (byte b : shared) bits |= b;
        if (bits == 0) return fail(Failure.BadMessage);
        return Result.succeed(shared);
    }

    /** Section 12.3 AESGCM: 32 zero bits, then the counter as a 64-bit big-endian integer. */
    private static byte[] nonce(BigInteger n) {
        byte[] bytes = new byte[12];
        byte[] be = n.toByteArray();
        // toByteArray may carry a leading sign byte; copy the low 8 bytes.
        for (int i = 0; i < 8 && i < be.length; i++) bytes[11 - i] = be[be.length - 1 - i];
        return bytes;
    }

    /** Section 12.3 ENCRYPT: the 16-byte tag is appended to the ciphertext. */
    private static byte[] encrypt(byte[] k, BigInteger n, byte[] ad, byte[] plaintext) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(k, "AES"), new GCMParameterSpec(TAGLEN * 8, nonce(n)));
            if (ad.length > 0) c.updateAAD(ad);
            return c.doFinal(plaintext);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Section 12.3 DECRYPT. */
    private static Result<byte[]> decrypt(byte[] k, BigInteger n, byte[] ad, byte[] ciphertext) {
        if (ciphertext.length < TAGLEN) return fail(Failure.BadMessage);
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(k, "AES"), new GCMParameterSpec(TAGLEN * 8, nonce(n)));
            if (ad.length > 0) c.updateAAD(ad);
            return Result.succeed(c.doFinal(ciphertext));
        } catch (GeneralSecurityException ex) {
            return fail(Failure.BadMessage);
        }
    }

    private static byte[] concat(List<byte[]> parts) {
        int total = 0;
        for (byte[] p : parts) total += p.length;
        byte[] out = new byte[total];
        int offset = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, offset, p.length);
            offset += p.length;
        }
        return out;
    }

    /** Section 4.3 HKDF with two outputs, the only count XX uses. */
    private static byte[][] hkdf(byte[] chainingKey, byte[] inputKeyMaterial) {
        byte[] tempKey = hmac(chainingKey, inputKeyMaterial);
        byte[] output1 = hmac(tempKey, new byte[] {0x01});
        byte[] second = new byte[output1.length + 1];
        System.arraycopy(output1, 0, second, 0, output1.length);
        second[output1.length] = 0x02;
        return new byte[][] {output1, hmac(tempKey, second)};
    }

    private static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            // SecretKeySpec rejects an empty key; HMAC pads keys with zeros, so an empty key equals one zero byte.
            mac.init(new SecretKeySpec(key.length == 0 ? new byte[1] : key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static KeyPair derive(byte[] privateKey) {
        return new KeyPair(X25519.derivePublicKey(privateKey), privateKey);
    }

    private static KeyPair copyKeyPair(KeyPair pair) {
        return new KeyPair(pair.publicKey().clone(), pair.privateKey().clone());
    }
}
