package opencode.core.machine;

import static effect4j.test.Expect.*;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HexFormat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Port of packages/core/test/machine-x25519.test.ts (subject: machine/x25519.workerd, namespace X25519). */
class MachineX25519Test {
    private static final SecureRandom RANDOM = new SecureRandom();

    private static byte[] hex(String value) {
        return HexFormat.of().parseHex(value);
    }

    private static byte[] randomBytes(int n) {
        byte[] b = new byte[n];
        RANDOM.nextBytes(b);
        return b;
    }

    // The runtime's own X25519 (the JDK's, in place of node:crypto).
    private static byte[] runtimePublicKey(byte[] key) {
        return X25519.derivePublicKey(key);
    }

    private static byte[] runtimeShared(byte[] key, byte[] u) {
        return X25519.sharedSecret(key, u);
    }

    private static void eq(byte[] actual, byte[] expected) {
        expect(Arrays.equals(actual, expected)).toBe(true);
    }

    @Test
    @DisplayName("reproduces RFC 7748 section 5.2's vectors")
    void rfc52Vectors() {
        eq(
                X25519Workerd.scalarMult(
                        hex("a546e36bf0527c9d3b16154b82465edd62144c0ac1fc5a18506a2244ba449ac4"),
                        hex("e6db6867583030db3594c1a424b15f7c726624ec26b3353b10a903a6d0ab1c4c")),
                hex("c3da55379de9c6908e94ea4df28d084f32eccf03491c71f754b4075577a28552"));
        // The top bit of this u is set, and must be ignored.
        eq(
                X25519Workerd.scalarMult(
                        hex("4b66e9d4d1b4673c5ad22691957d6af5c11b6421e0ea01d42ca4169e7918ba0d"),
                        hex("e5210f12786811d3f4b7959d0538ae2c31dbe7106fc03c3efc4cd549c715a493")),
                hex("95cbde9476e8907d7aade45cb4b873f88b595a68799fa152e6f8f7647aac7957"));
    }

    @Test
    @DisplayName("reproduces RFC 7748 section 5.2's iterated vector after 1 iteration")
    void iterated() {
        byte[] k = X25519Workerd.BASE.clone();
        byte[] u = X25519Workerd.BASE.clone();
        for (int i = 0; i < 1; i++) {
            byte[] next = X25519Workerd.scalarMult(k, u);
            u = k;
            k = next;
        }
        eq(k, hex("422c8e7a6227d7bca1350b3e2bb7279f7897b87bb6854b783c60e80311ae3079"));
    }

    @Test
    @DisplayName("reproduces RFC 7748 section 6.1's Diffie-Hellman")
    void dh61() {
        byte[] alice = hex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a");
        byte[] bob = hex("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb");
        byte[] alicePublic = X25519Workerd.scalarMult(alice, X25519Workerd.BASE);
        byte[] bobPublic = X25519Workerd.scalarMult(bob, X25519Workerd.BASE);
        eq(alicePublic, hex("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a"));
        eq(bobPublic, hex("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f"));
        byte[] shared = hex("4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742");
        eq(X25519Workerd.scalarMult(alice, bobPublic), shared);
        eq(X25519Workerd.scalarMult(bob, alicePublic), shared);
    }

    @Test
    @DisplayName("agrees with this runtime's X25519 on 64 random key pairs and peer keys")
    void agreesWithRuntime() {
        for (int i = 0; i < 64; i++) {
            byte[] local = randomBytes(32);
            byte[] remote = randomBytes(32);
            eq(X25519Workerd.scalarMult(local, X25519Workerd.BASE), runtimePublicKey(local));
            eq(X25519Workerd.scalarMult(local, runtimePublicKey(remote)), runtimeShared(local, runtimePublicKey(remote)));
            // Arbitrary bytes as u, top bit and non-canonical values included, the way a peer can send them.
            byte[] u = randomBytes(32);
            eq(X25519Workerd.scalarMult(local, u), runtimeShared(local, u));
        }
    }

    @Test
    @DisplayName("gives all zeros for a low-order point")
    void lowOrder() {
        for (byte[] point : new byte[][] {
            new byte[32],
            hex("0100000000000000000000000000000000000000000000000000000000000000"),
            hex("e0eb7a7c3b41b8ae1656e3faf19fc46ada098deb9c32b1fd866205165f49b800"),
            hex("5f9c95bca3508c24b1d0b1559c83ef5b04445cc4581c8e86d8224eddd09f1157"),
            hex("ecffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f"),
            hex("edffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f"),
            hex("eeffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f"),
        }) eq(X25519Workerd.scalarMult(randomBytes(32), point), new byte[32]);
    }

    @Test
    @DisplayName("never writes to its inputs")
    void neverWrites() {
        byte[] k = randomBytes(32);
        byte[] u = runtimePublicKey(randomBytes(32));
        byte[] kCopy = k.clone();
        byte[] uCopy = u.clone();
        X25519Workerd.scalarMult(k, u);
        eq(k, kCopy);
        eq(u, uCopy);
    }

    @Test
    @DisplayName("throws RangeError on non-32-byte keys")
    void throwsRangeError() {
        byte[] valid = randomBytes(32);
        for (int length : new int[] {0, 1, 16, 31, 33}) {
            expect(() -> X25519Workerd.derivePublicKey(new byte[length])).toThrow(IllegalArgumentException.class);
            expect(() -> X25519Workerd.scalarMult(new byte[length], valid)).toThrow(IllegalArgumentException.class);
            expect(() -> X25519Workerd.scalarMult(valid, new byte[length])).toThrow(IllegalArgumentException.class);
        }
    }
}
