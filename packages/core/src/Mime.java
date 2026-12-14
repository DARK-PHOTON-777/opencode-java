package opencode.core;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import opencode.ai.utils.MediaType;

/**
 * PARTIAL port of core/src/mime.ts (namespace {@code Mime}). Ported: {@link #detectMedia} and {@link #AUDIO_VIDEO},
 * which the read tool needs. {@code detect}, {@code essence}, base64 validation and {@code isTextual} are not ported.
 * {@code Media.detectMediaType} from {@code @opencode/ai/effect} is {@link MediaType#detectMediaType}.
 */
public final class Mime {
    private Mime() {}

    /** Upstream {@code audioVideo}. */
    public static final Set<String> AUDIO_VIDEO = Set.of(
            "audio/wav", "audio/mpeg", "audio/aiff", "audio/aac", "audio/ogg", "audio/flac", "audio/mp4",
            "video/mp4", "video/mpeg", "video/quicktime", "video/x-msvideo", "video/x-flv", "video/webm",
            "video/x-ms-wmv", "video/3gpp");

    private static final Pattern PDF_HEADER = Pattern.compile("%PDF-\\d\\.\\d\\s*%[\\x80-\\xff]{4}");

    /** Upstream {@code detectMedia}: the media type of magic bytes, or null (upstream {@code undefined}). */
    public static String detectMedia(byte[] bytes) {
        if (startsWith(bytes, 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)) return "image/png";
        if (startsWith(bytes, 0xff, 0xd8, 0xff)) return "image/jpeg";
        String signature = ascii(bytes, 0, 6);
        if (signature.equals("GIF87a") || signature.equals("GIF89a")) return "image/gif";
        if (bytes.length >= 18 && startsWith(bytes, 0x42, 0x4d)) {
            long pixels = u32le(bytes, 10);
            long dib = u32le(bytes, 14);
            boolean known = dib == 12 || dib == 16 || dib == 40 || dib == 52 || dib == 56 || dib == 64
                    || dib == 108 || dib == 124;
            if (known && pixels >= 14 + dib) return "image/bmp";
        }
        if (startsWith(bytes, 0x25, 0x50, 0x44, 0x46, 0x2d)) return "application/pdf";
        if (startsWith(bytes, 0x52, 0x49, 0x46, 0x46) && bytes.length >= 12
                && startsWith(java.util.Arrays.copyOfRange(bytes, 8, bytes.length), 0x57, 0x45, 0x42, 0x50)) {
            return "image/webp";
        }
        // Audio, video and ISO-BMFF images share the model layer's sniffer.
        String container = MediaType.detectMediaType(bytes);
        if (container != null && (container.startsWith("audio/") || container.startsWith("video/")
                || container.equals("image/avif") || container.equals("image/heic"))) {
            return container;
        }
        Matcher pdf = PDF_HEADER.matcher(ascii(bytes, 0, 1024));
        if (pdf.find() && pdf.start() > 0 && isText(java.util.Arrays.copyOfRange(bytes, 0, pdf.start()))
                && !isText(bytes)) {
            return "application/pdf";
        }
        return null;
    }

    private static String ascii(byte[] bytes, int start, int end) {
        int e = Math.min(end, bytes.length);
        if (start >= e) return "";
        return new String(bytes, start, e - start, StandardCharsets.ISO_8859_1);
    }

    private static boolean startsWith(byte[] bytes, int... prefix) {
        if (bytes.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) {
            if ((bytes[i] & 0xff) != prefix[i]) return false;
        }
        return true;
    }

    private static long u32le(byte[] bytes, int at) {
        return (bytes[at] & 0xffL) | (bytes[at + 1] & 0xffL) << 8 | (bytes[at + 2] & 0xffL) << 16
                | (bytes[at + 3] & 0xffL) << 24;
    }

    /** Upstream {@code isText}: empty, or valid UTF-8 without NUL (a truncated tail is not an error). */
    private static boolean isText(byte[] bytes) {
        if (bytes.length == 0) return true;
        for (byte b : bytes) {
            if (b == 0) return false;
        }
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        return !decoder.decode(ByteBuffer.wrap(bytes), CharBuffer.allocate(bytes.length + 1), false).isError();
    }
}
