package opencode.core.machine;

/**
 * Port of machine/x25519.workerd.ts (namespace X25519). X25519 as RFC 7748 section 5 defines it, in plain Java arithmetic
 * (TweetNaCl field arithmetic: an element of GF(2^255 - 19) is 16 signed limbs of 16 bits). Nothing branches on or indexes
 * by a secret: the ladder swaps with a mask, and every loop runs a fixed number of times.
 */
public final class X25519Workerd {
    private X25519Workerd() {}

    private static long[] field(long... limbs) {
        long[] out = new long[16];
        System.arraycopy(limbs, 0, out, 0, limbs.length);
        return out;
    }

    /** (A - 2) / 4 for Curve25519's A = 486662. */
    private static final long[] A24 = field(0xdb41, 1);
    /** The u-coordinate of the base point, 9. */
    public static final byte[] BASE = base();

    private static byte[] base() {
        byte[] b = new byte[32];
        b[0] = 9;
        return b;
    }

    public static byte[] derivePublicKey(byte[] privateKey) {
        return scalarMult(privateKey, BASE);
    }

    /** Shared secret, or null (undefined upstream) when a key is not 32 bytes. */
    public static byte[] sharedSecret(byte[] privateKey, byte[] peerPublicKey) {
        return privateKey.length == 32 && peerPublicKey.length == 32 ? scalarMult(privateKey, peerPublicKey) : null;
    }

    /**
     * RFC 7748 X25519(k, u): the u-coordinate of k times the point at u, both 32 bytes little-endian. k is clamped and the
     * top bit of u is ignored, as the RFC requires. The result is all zeros for a low-order u; the caller decides whether
     * that is an error.
     */
    public static byte[] scalarMult(byte[] k, byte[] u) {
        if (k.length != 32 || u.length != 32)
            throw new IllegalArgumentException("X25519 inputs must be 32 bytes, got " + k.length + " and " + u.length);
        int[] scalar = new int[32];
        for (int i = 0; i < 32; i++) scalar[i] = k[i] & 0xff;
        scalar[0] &= 248;
        scalar[31] = (scalar[31] & 127) | 64;
        long[] x1 = unpack(u);
        long[] x2 = field(1);
        long[] z2 = field();
        long[] x3 = field(x1);
        long[] z3 = field(1);
        long[] a = field(), aa = field(), b = field(), bb = field(), e = field(), c = field(), d = field(), da = field(),
                cb = field();
        int swap = 0;
        for (int t = 254; t >= 0; t--) {
            int bit = (scalar[t >>> 3] >>> (t & 7)) & 1;
            swap ^= bit;
            select(x2, x3, swap);
            select(z2, z3, swap);
            swap = bit;
            add(a, x2, z2);
            square(aa, a);
            sub(b, x2, z2);
            square(bb, b);
            sub(e, aa, bb);
            add(c, x3, z3);
            sub(d, x3, z3);
            mul(da, d, a);
            mul(cb, c, b);
            add(x3, da, cb);
            square(x3, x3);
            sub(z3, da, cb);
            square(z3, z3);
            mul(z3, z3, x1);
            mul(x2, aa, bb);
            mul(z2, A24, e);
            add(z2, z2, aa);
            mul(z2, z2, e);
        }
        select(x2, x3, swap);
        select(z2, z3, swap);
        invert(z2, z2);
        mul(x2, x2, z2);
        return pack(x2);
    }

    /** Propagates carries so every limb is back under 2^16, folding the top carry into limb 0 as 2^256 = 38. */
    private static void carry(long[] o) {
        long c = 1;
        for (int i = 0; i < 16; i++) {
            long v = o[i] + c + 65535;
            c = Math.floorDiv(v, 65536L);
            o[i] = v - c * 65536;
        }
        o[0] += c - 1 + 37 * (c - 1);
    }

    /** Swaps p and q when bit is 1 and leaves them when it is 0, doing the same work either way. */
    private static void select(long[] p, long[] q, int bit) {
        int mask = ~(bit - 1);
        for (int i = 0; i < 16; i++) {
            int t = mask & ((int) p[i] ^ (int) q[i]);
            p[i] = (int) p[i] ^ t;
            q[i] = (int) q[i] ^ t;
        }
    }

    private static void add(long[] o, long[] a, long[] b) {
        for (int i = 0; i < 16; i++) o[i] = a[i] + b[i];
    }

    private static void sub(long[] o, long[] a, long[] b) {
        for (int i = 0; i < 16; i++) o[i] = a[i] - b[i];
    }

    private static void mul(long[] o, long[] a, long[] b) {
        long[] product = new long[31];
        for (int i = 0; i < 16; i++) for (int j = 0; j < 16; j++) product[i + j] += a[i] * b[j];
        for (int i = 0; i < 15; i++) product[i] += 38 * product[i + 16];
        System.arraycopy(product, 0, o, 0, 16);
        carry(o);
        carry(o);
    }

    private static void square(long[] o, long[] a) {
        mul(o, a, a);
    }

    /** a^(p - 2) = 1 / a, by Fermat: p - 2 = 2^255 - 21 has every bit from 254 down set but bits 4 and 2. */
    private static void invert(long[] o, long[] a) {
        long[] c = field(a);
        for (int i = 253; i >= 0; i--) {
            square(c, c);
            if (i != 2 && i != 4) mul(c, c, a);
        }
        System.arraycopy(c, 0, o, 0, 16);
    }

    private static long[] unpack(byte[] bytes) {
        long[] o = field();
        for (int i = 0; i < 16; i++) o[i] = (bytes[2 * i] & 0xff) + ((bytes[2 * i + 1] & 0xff) << 8);
        o[15] &= 0x7fff;
        return o;
    }

    /** The canonical 32 bytes of n, fully reduced mod p. */
    private static byte[] pack(long[] n) {
        long[] t = field(n);
        long[] m = field();
        carry(t);
        carry(t);
        carry(t);
        for (int j = 0; j < 2; j++) {
            m[0] = t[0] - 0xffed;
            for (int i = 1; i < 15; i++) {
                m[i] = t[i] - 0xffff - ((m[i - 1] >> 16) & 1);
                m[i - 1] &= 0xffff;
            }
            m[15] = t[15] - 0x7fff - ((m[14] >> 16) & 1);
            int borrow = (int) ((m[15] >> 16) & 1);
            m[14] &= 0xffff;
            select(t, m, 1 - borrow);
        }
        byte[] out = new byte[32];
        for (int i = 0; i < 16; i++) {
            out[2 * i] = (byte) (t[i] & 0xff);
            out[2 * i + 1] = (byte) (t[i] >> 8);
        }
        return out;
    }
}
