package opencode.ai.utils;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

public final class MediaType {
    private MediaType() {}

    private static String ascii(byte[] bytes, int start, int end) {
        StringBuilder sb = new StringBuilder();
        int e = Math.min(end, bytes.length);
        for (int i = start; i < e; i++) sb.append((char) (bytes[i] & 0xff));
        return sb.toString();
    }

    private static int at(byte[] bytes, int i) {
        return bytes[i] & 0xff;
    }

    private static boolean startsWith(byte[] bytes, int... prefix) {
        if (bytes.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) if (at(bytes, i) != prefix[i]) return false;
        return true;
    }

    private static boolean in(String v, String... xs) {
        for (String x : xs) if (x.equals(v)) return true;
        return false;
    }

    /**
     * Sniff a media type from leading magic bytes. Anything unknown is null (upstream {@code undefined}) so callers
     * can fall back to a provider-declared type or application/octet-stream.
     */
    public static String detectMediaType(byte[] bytes) {
        if (startsWith(bytes, 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)) return "image/png";
        if (startsWith(bytes, 0xff, 0xd8, 0xff)) return "image/jpeg";
        if (startsWith(bytes, 0x47, 0x49, 0x46, 0x38)) return "image/gif";
        if (bytes.length >= 12 && ascii(bytes, 0, 4).equals("RIFF")) {
            String riffType = ascii(bytes, 8, 12);
            if (riffType.equals("WEBP")) return "image/webp";
            if (riffType.equals("WAVE")) return "audio/wav";
            if (riffType.equals("AVI ")) return "video/x-msvideo";
        }
        if (bytes.length >= 12 && ascii(bytes, 0, 4).equals("FORM") && in(ascii(bytes, 8, 12), "AIFF", "AIFC"))
            return "audio/aiff";
        if (startsWith(bytes, 0x25, 0x50, 0x44, 0x46)) return "application/pdf";
        if (bytes.length >= 12 && ascii(bytes, 4, 8).equals("ftyp")) {
            // AVIF, HEIC, QuickTime and M4A share MP4's container; the major brand tells them apart, and generic HEIF
            // brands list avif/avis among the compatible brands that follow the minor version.
            String brand = ascii(bytes, 8, 12);
            long size = ((long) at(bytes, 0) << 24) | (at(bytes, 1) << 16) | (at(bytes, 2) << 8) | at(bytes, 3);
            long boxEnd = Math.min(size, bytes.length);
            boolean generic = brand.equals("mif1") || brand.equals("msf1");
            boolean compatAvif = false;
            long n = Math.max(0, Math.floorDiv(boxEnd - 16, 4L));
            for (int i = 0; i < n; i++) {
                String c = ascii(bytes, 16 + i * 4, 20 + i * 4);
                if (c.equals("avif") || c.equals("avis")) compatAvif = true;
            }
            if (brand.equals("avif") || brand.equals("avis") || (generic && compatAvif)) return "image/avif";
            if (generic || in(brand, "heic", "heix", "hevc", "hevx")) return "image/heic";
            if (brand.equals("qt  ")) return "video/quicktime";
            if (brand.equals("M4A ")) return "audio/mp4";
            return "video/mp4";
        }
        // EBML header; its DocType element (ID 0x4282) names WebM or Matroska within the first few dozen bytes.
        if (startsWith(bytes, 0x1a, 0x45, 0xdf, 0xa3))
            return ascii(bytes, 4, 64).contains("B\u0082\u0088matroska") ? "video/x-matroska" : "video/webm";
        // ID3v2 tag: "ID3" and a major version of 2 to 4.
        if (startsWith(bytes, 0x49, 0x44, 0x33) && bytes.length > 3 && at(bytes, 3) >= 2 && at(bytes, 3) <= 4)
            return "audio/mpeg";
        if (bytes.length >= 3 && at(bytes, 0) == 0xff) {
            int b1 = at(bytes, 1);
            int b2 = at(bytes, 2);
            // AAC ADTS: a 12-bit sync and layer bits 00.
            if ((b1 & 0xf6) == 0xf0) return "audio/aac";
            // MPEG audio Layer II or III frame; Layer I is left out because its header matches a UTF-16LE BOM.
            int layer = (b1 >> 1) & 0x03;
            if ((b1 & 0xe0) == 0xe0
                    && ((b1 >> 3) & 0x03) != 1
                    && (layer == 1 || layer == 2)
                    && (b2 >> 4) != 0x0f
                    && ((b2 >> 2) & 0x03) != 0x03) return "audio/mpeg";
        }
        // An Ogg page; a Theora identification header in the first packet marks video.
        if (startsWith(bytes, 0x4f, 0x67, 0x67, 0x53, 0x00))
            return ascii(bytes, 28, 35).equals("\u0080theora") ? "video/ogg" : "audio/ogg";
        if (startsWith(bytes, 0x66, 0x4c, 0x61, 0x43)) return "audio/flac";
        return null;
    }

    public static final Map<String, String> EXTENSIONS;

    static {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("png", "image/png");
        m.put("jpg", "image/jpeg");
        m.put("jpeg", "image/jpeg");
        m.put("gif", "image/gif");
        m.put("webp", "image/webp");
        m.put("avif", "image/avif");
        m.put("heic", "image/heic");
        m.put("heif", "image/heif");
        m.put("pdf", "application/pdf");
        m.put("mp4", "video/mp4");
        m.put("mov", "video/quicktime");
        m.put("webm", "video/webm");
        m.put("mkv", "video/x-matroska");
        m.put("avi", "video/x-msvideo");
        m.put("mp3", "audio/mpeg");
        m.put("m4a", "audio/mp4");
        m.put("wav", "audio/wav");
        m.put("ogg", "audio/ogg");
        m.put("flac", "audio/flac");
        m.put("aac", "audio/aac");
        m.put("aif", "audio/aiff");
        m.put("aiff", "audio/aiff");
        m.put("txt", "text/plain");
        m.put("md", "text/markdown");
        m.put("csv", "text/csv");
        EXTENSIONS = java.util.Collections.unmodifiableMap(m);
    }

    private static String extensionMediaType(String path) {
        return EXTENSIONS.get(path.substring(path.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT));
    }

    /** Media type of a file's contents: sniffed magic bytes, then the path's extension. Null when unknown. */
    public static String fileMediaType(byte[] bytes, String path) {
        String detected = detectMediaType(bytes);
        return detected != null ? detected : extensionMediaType(path);
    }

    public static final Map<String, String> EXTENSION_ALIASES = Map.of(
            "audio/mp3", "mp3",
            "audio/m4a", "m4a",
            "audio/x-m4a", "m4a",
            "audio/webm", "webm",
            "audio/wave", "wav",
            "audio/x-wav", "wav",
            "audio/x-flac", "flac");

    /** File extension for a media type, or null (upstream {@code undefined}). */
    public static String mediaTypeExtension(String mediaType) {
        int semi = mediaType.indexOf(';');
        String type = (semi < 0 ? mediaType : mediaType.substring(0, semi)).strip().toLowerCase(Locale.ROOT);
        String alias = EXTENSION_ALIASES.get(type);
        if (alias != null) return alias;
        for (Map.Entry<String, String> e : EXTENSIONS.entrySet()) if (e.getValue().equals(type)) return e.getKey();
        return null;
    }
}
