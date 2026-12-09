package opencode.core;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Upstream core/src/pdf.ts (namespace {@code Pdf}). */
public final class Pdf {
    private Pdf() {}

    // The standard security handler pads every password to 32 bytes with this string, so it also stands for an empty one.
    private static final byte[] PADDING = hex("28bf4e5e4e758a4164004e56fffa01082e2e00b6d0683e802f0ca9fe6453697a");

    private static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return out;
    }

    /** A PDF object reference ({@code 12 0 R}). */
    record Ref(long ref, long generation) {}

    private record Parsed(Object value, int end) {}

    private static byte[] md5(byte[]... parts) {
        return digest("MD5", parts);
    }

    private static byte[] digest(String alg, byte[]... parts) {
        try {
            MessageDigest d = MessageDigest.getInstance(alg);
            for (byte[] p : parts) d.update(p);
            return d.digest();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] sub(byte[] b, int from, int to) {
        int end = Math.min(to, b.length);
        return from >= end ? new byte[0] : Arrays.copyOfRange(b, from, end);
    }

    /**
     * Whether the PDF can only be opened with a password. Permissions-only encryption (an empty open password) opens
     * without one, and providers read it, so only the open password counts. A PDF this cannot parse is assumed to open.
     */
    public static boolean needsPassword(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.ISO_8859_1);
        if (!text.contains("/Encrypt")) return false;
        Map<String, Object> encrypt = encryptDictionary(text);
        if (encrypt == null) return false;
        // Public-key handlers open only with the recipient's certificate.
        Object filter = encrypt.get("Filter");
        if (filter instanceof String f && !f.equals("/Standard")) return true;
        Object revisionV = encrypt.get("R");
        Object owner = encrypt.get("O");
        Object user = encrypt.get("U");
        if (!(revisionV instanceof Double) || !(owner instanceof byte[] ownerB) || !(user instanceof byte[] userB))
            return false;
        double revisionD = (Double) revisionV;
        if (revisionD >= 5) return !Arrays.equals(hardened(sub(userB, 32, 40), revisionD), sub(userB, 0, 32));
        Object id = lastValue(text, "ID", v -> v instanceof List<?> l && !l.isEmpty() && l.get(0) instanceof byte[]);
        byte[] first = id instanceof List<?> l && !l.isEmpty() && l.get(0) instanceof byte[] b ? b : new byte[0];
        Object version = encrypt.get("V");
        Object length = encrypt.get("Length");
        int keyLength = version instanceof Double v && v == 4
                ? 16
                : revisionD == 2 || !(length instanceof Double) ? 5 : (int) ((Double) length / 8);
        byte[] key = fileKey(ownerB, encrypt.get("P"), first, revisionD, keyLength, !Boolean.FALSE.equals(encrypt.get("EncryptMetadata")));
        if (revisionD == 2) return !Arrays.equals(rc4(key, PADDING), sub(userB, 0, 32));
        byte[] check = md5(PADDING, first);
        for (int round = 0; round < 20; round++) {
            byte[] k = new byte[key.length];
            for (int i = 0; i < key.length; i++) k[i] = (byte) (key[i] ^ round);
            check = rc4(k, check);
        }
        return !Arrays.equals(check, sub(userB, 0, 16));
    }

    /** Algorithm 2 of ISO 32000-1, for the empty password. */
    private static byte[] fileKey(byte[] owner, Object permissionsV, byte[] id, double revision, int length, boolean metadata) {
        int p = permissionsV instanceof Double d ? (int) (long) (double) d : 0;
        byte[] permissions = {(byte) p, (byte) (p >> 8), (byte) (p >> 16), (byte) (p >> 24)};
        byte[] key;
        if (revision >= 4 && !metadata)
            key = md5(PADDING, sub(owner, 0, 32), permissions, id, new byte[] {-1, -1, -1, -1});
        else key = md5(PADDING, sub(owner, 0, 32), permissions, id);
        key = sub(key, 0, length);
        if (revision < 3) return key;
        for (int i = 0; i < 50; i++) key = sub(md5(key), 0, length);
        return key;
    }

    /** The AES-256 password hash for the empty password: plain SHA-256 at revision 5, algorithm 2.B of ISO 32000-2 at 6. */
    private static byte[] hardened(byte[] salt, double revision) {
        byte[] key = digest("SHA-256", salt);
        if (revision == 5) return key;
        int last = 0;
        try {
            for (int round = 0; round < 64 || last > round - 32; round++) {
                Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
                cipher.init(
                        Cipher.ENCRYPT_MODE,
                        new SecretKeySpec(sub(key, 0, 16), "AES"),
                        new IvParameterSpec(sub(key, 16, 32)));
                byte[] block = new byte[64 * key.length];
                for (int i = 0; i < 64; i++) System.arraycopy(key, 0, block, i * key.length, key.length);
                byte[] encrypted = cipher.doFinal(block);
                int sum = 0;
                for (int i = 0; i < 16; i++) sum += encrypted[i] & 0xff;
                key = digest(new String[] {"SHA-256", "SHA-384", "SHA-512"}[sum % 3], encrypted);
                last = encrypted[encrypted.length - 1] & 0xff;
            }
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
        return sub(key, 0, 32);
    }

    private static byte[] rc4(byte[] key, byte[] data) {
        int[] state = new int[256];
        for (int i = 0; i < 256; i++) state[i] = i;
        for (int i = 0, j = 0; i < 256; i++) {
            j = (j + state[i] + (key[i % key.length] & 0xff)) & 255;
            int t = state[i];
            state[i] = state[j];
            state[j] = t;
        }
        byte[] out = new byte[data.length];
        for (int index = 0, i = 0, j = 0; index < data.length; index++) {
            i = (i + 1) & 255;
            j = (j + state[i]) & 255;
            int t = state[i];
            state[i] = state[j];
            state[j] = t;
            out[index] = (byte) ((data[index] & 0xff) ^ state[(state[i] + state[j]) & 255]);
        }
        return out;
    }

    // The newest trailer's /Encrypt entry, either the dictionary itself or a reference to its object. The encryption
    // dictionary is never in an object stream, so the object is found as plain text.
    @SuppressWarnings("unchecked")
    private static Map<String, Object> encryptDictionary(String text) {
        Object value = lastValue(text, "Encrypt", null);
        if (value instanceof Map<?, ?> m) return (Map<String, Object>) m;
        if (!(value instanceof Ref ref)) return null;
        Matcher m = Pattern.compile("(?<![0-9])" + ref.ref() + "\\s+" + ref.generation() + "\\s+obj(?![A-Za-z0-9])")
                .matcher(text);
        int at = -1;
        while (m.find()) at = m.end();
        if (at < 0) return null;
        Parsed p = parse(text, at);
        Object dictionary = p == null ? null : p.value();
        return dictionary instanceof Map<?, ?> d ? (Map<String, Object>) d : null;
    }

    private static Object lastValue(String text, String key, java.util.function.Predicate<Object> accept) {
        Matcher m = Pattern.compile("/" + key + "(?![A-Za-z0-9#])").matcher(text);
        List<Integer> ends = new ArrayList<>();
        while (m.find()) ends.add(m.end());
        for (int i = ends.size() - 1; i >= 0; i--) {
            Parsed p = parse(text, ends.get(i));
            Object value = p == null ? null : p.value();
            if (accept == null || accept.test(value)) return value;
        }
        return null;
    }

    private static final String DELIM = "\\x00\\t\\n\\f\\r ()<>\\[\\]{}/%";
    private static final Pattern TOKEN = Pattern.compile("^/?[^" + DELIM + "]*");
    private static final Pattern NUMBER = Pattern.compile("^[+-]?(\\d+\\.?\\d*|\\.\\d+)$");
    private static final Pattern REFERENCE = Pattern.compile("^\\s+(\\d+)\\s+R(?![^" + DELIM + "])");
    private static final Pattern DIGITS = Pattern.compile("^\\d+$");
    private static final Pattern OCTAL = Pattern.compile("^[0-7]{1,3}");

    private static boolean whitespace(char c) {
        return c == 0 || c == '\t' || c == '\n' || c == '\f' || c == '\r' || c == ' ';
    }

    /** Reads the PDF object at {@code start}; names keep their slash, and anything unknown parses as null. */
    private static Parsed parse(String text, int start) {
        int index = skip(text, start);
        if (index >= text.length()) return null;
        char ch = text.charAt(index);
        if (text.startsWith("<<", index)) {
            Map<String, Object> map = new LinkedHashMap<>();
            int at = skip(text, index + 2);
            while (at < text.length() && !text.startsWith(">>", at)) {
                Parsed key = parse(text, at);
                if (key == null || !(key.value() instanceof String ks) || !ks.startsWith("/")) return null;
                Parsed value = parse(text, key.end());
                if (value == null) return null;
                map.put(ks.substring(1), value.value());
                at = skip(text, value.end());
            }
            return new Parsed(map, at + 2);
        }
        if (ch == '<') {
            int end = text.indexOf('>', index);
            if (end == -1) return null;
            String hex = text.substring(index + 1, end).replaceAll("[^0-9a-fA-F]", "");
            if (hex.length() % 2 == 1) hex = hex + "0";
            return new Parsed(hex(hex), end + 1);
        }
        if (ch == '(') return literal(text, index);
        if (ch == '[') {
            List<Object> items = new ArrayList<>();
            int at = skip(text, index + 1);
            while (at < text.length() && text.charAt(at) != ']') {
                Parsed item = parse(text, at);
                if (item == null) return null;
                items.add(item.value());
                at = skip(text, item.end());
            }
            return new Parsed(items, at + 1);
        }
        Matcher tm = TOKEN.matcher(text.substring(index, Math.min(text.length(), index + 256)));
        tm.find();
        String token = tm.group();
        int end = index + token.length();
        if (token.startsWith("/")) return new Parsed(token, end);
        if (token.equals("true") || token.equals("false")) return new Parsed(token.equals("true"), end);
        if (!NUMBER.matcher(token).find()) return token.isEmpty() ? null : new Parsed(null, end);
        Matcher rm = REFERENCE.matcher(text.substring(end, Math.min(text.length(), end + 32)));
        if (rm.find() && DIGITS.matcher(token).find())
            return new Parsed(new Ref(Long.parseLong(token), Long.parseLong(rm.group(1))), end + rm.group().length());
        return new Parsed(Double.parseDouble(token), end);
    }

    private static Parsed literal(String text, int start) {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        int depth = 1;
        for (int at = start + 1; at < text.length(); at++) {
            char ch = text.charAt(at);
            if (ch == ')' && --depth == 0) return new Parsed(bytes.toByteArray(), at + 1);
            if (ch == '(') depth++;
            if (ch != '\\') {
                bytes.write(ch);
                continue;
            }
            at++;
            if (at >= text.length()) return null;
            char next = text.charAt(at);
            Matcher om = OCTAL.matcher(text.substring(at, Math.min(text.length(), at + 3)));
            if (om.find()) {
                bytes.write(Integer.parseInt(om.group(), 8) & 255);
                at += om.group().length() - 1;
                continue;
            }
            if (next == '\r' && at + 1 < text.length() && text.charAt(at + 1) == '\n') at++;
            if (next == '\r' || next == '\n') continue;
            Map<Character, Integer> escapes = Map.of('n', 10, 'r', 13, 't', 9, 'b', 8, 'f', 12);
            Integer escaped = escapes.get(next);
            bytes.write(escaped != null ? escaped : next);
        }
        return null;
    }

    private static int skip(String text, int start) {
        int at = start;
        while (at < text.length()) {
            if (whitespace(text.charAt(at))) {
                at++;
                continue;
            }
            if (text.charAt(at) != '%') return at;
            while (at < text.length() && text.charAt(at) != '\n' && text.charAt(at) != '\r') at++;
        }
        return at;
    }
}
