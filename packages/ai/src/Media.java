package opencode.ai;

import effect4j.Effect;
import effect4j.Stream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import opencode.ai.schema.Errors;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.utils.MediaType;

/**
 * Port of media.ts ({@code export * as Media}): media assets, their sources, and constructors.
 *
 * <p>The Schema codecs ({@code Source}, {@code Info}, {@code AssetEncoded}, {@code AssetSchema}, {@code ImageAssetSchema})
 * are represented by the Java records and {@link Asset#toJSON()}; the codec wiring is not ported.
 * {@code url} sources download through {@link #downloader}, which the route executor installs (m10-ai-02); until it
 * is set, downloads fail with a typed InvalidRequest.
 */
public final class Media {
    private Media() {}

    private static final String OCTET_STREAM = "application/octet-stream";

    /** Typed invalid-request failure for synchronous constructors, which throw in upstream. */
    public static final class Invalid extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final AIError error;

        public Invalid(String message, AIError error) {
            super(message);
            this.error = error;
        }

        public AIError error() {
            return error;
        }
    }

    // ---------------------------------------------------------------------------
    // Source: the serializable wire/persistence form of a media asset
    // ---------------------------------------------------------------------------

    /** Where an asset's payload lives. */
    public sealed interface Source permits BytesSource, Base64Source, UrlSource, RefSource {
        String type();

        String mediaType();
    }

    public record BytesSource(byte[] data, String mediaType) implements Source {
        @Override
        public String type() {
            return "bytes";
        }

        // Value semantics like a TS Uint8Array compared by content: the generated equals would compare array identity.
        @Override
        public boolean equals(Object other) {
            return other instanceof BytesSource that
                    && java.util.Arrays.equals(data, that.data)
                    && java.util.Objects.equals(mediaType, that.mediaType);
        }

        @Override
        public int hashCode() {
            return 31 * java.util.Arrays.hashCode(data) + java.util.Objects.hashCode(mediaType);
        }

        @Override
        public String toString() {
            return "BytesSource[data=" + java.util.Arrays.toString(data) + ", mediaType=" + mediaType + "]";
        }
    }

    public record Base64Source(String data, String mediaType) implements Source {
        @Override
        public String type() {
            return "base64";
        }
    }

    /** A remote URL; {@code expiresAt} is epoch milliseconds after which the provider no longer serves it. */
    public record UrlSource(String url, String mediaType, Long expiresAt) implements Source {
        @Override
        public String type() {
            return "url";
        }
    }

    /** A provider-side handle: OpenAI {@code file_id}, Gemini file URI, {@code gs://}, or a prior generation id. */
    public record RefSource(String provider, String id, String mediaType) implements Source {
        @Override
        public String type() {
            return "ref";
        }
    }

    // ---------------------------------------------------------------------------
    // Kind, Info
    // ---------------------------------------------------------------------------

    public enum Kind {
        IMAGE("image"),
        VIDEO("video"),
        AUDIO("audio"),
        DOCUMENT("document"),
        OTHER("other");

        private final String wire;

        Kind(String wire) {
            this.wire = wire;
        }

        public String wire() {
            return wire;
        }
    }

    /** The media type a kind is read from. */
    public static Kind kindOf(String mediaType) {
        String lower = mediaType.toLowerCase(Locale.ROOT);
        if (lower.startsWith("image/")) return Kind.IMAGE;
        if (lower.startsWith("video/")) return Kind.VIDEO;
        if (lower.startsWith("audio/")) return Kind.AUDIO;
        if (lower.equals("application/pdf") || lower.startsWith("text/")) return Kind.DOCUMENT;
        return Kind.OTHER;
    }

    /** Container-independent facts about the payload; raw PCM audio relies on these because it has no header. */
    public record Info(
            Double width,
            Double height,
            Double durationSeconds,
            Double sampleRate,
            Double channels,
            String encoding,
            String format) {}

    /** A synchronous view of an inline payload. */
    public record Inline(String mime, String base64, String dataUrl) {}

    // ---------------------------------------------------------------------------
    // Asset
    // ---------------------------------------------------------------------------

    /** Transient download credentials and middleware are runtime-only, never serialized. */
    public record AssetOptions(Info info, Object nativeMetadata, Map<String, String> headers, Object middleware) {
        public static final AssetOptions NONE = new AssetOptions(null, null, null, null);
    }

    /** Downloads a {@code url} source's bytes; installed by the route executor (route/executor, m10-ai-02). */
    public interface Downloader {
        Effect<byte[], AIError> download(UrlSource source, Map<String, String> headers, Object middleware);
    }

    private static volatile Downloader downloader;

    public static void installDownloader(Downloader next) {
        downloader = next;
    }

    private static AIError invalid(String message, Object cause) {
        return new AIError(new Errors.InvalidRequestError(
                message, null, null, cause instanceof Throwable t ? t : null, null, null));
    }

    private static Invalid invalidOf(String message) {
        return new Invalid(message, invalid(message, null));
    }

    /** Re-export of the magic-byte sniffer (media.ts {@code export { detectMediaType }}). */
    public static String detectMediaType(byte[] data) {
        return MediaType.detectMediaType(data);
    }

    /** A media asset: source, derived media type and kind, and optional metadata. */
    public static final class Asset {
        private final Source source;
        private final String mediaType;
        private final Kind kind;
        private final Info info;
        private final Long expiresAt;
        private final Object nativeMetadata;
        private final Map<String, String> headers;
        private final Object middleware;
        // Derived payload forms are cached on the instance; check-then-set, never observable through `source`.
        private byte[] cachedBytes;
        private String cachedBase64;

        public Asset(Source source, AssetOptions options) {
            AssetOptions o = options == null ? AssetOptions.NONE : options;
            this.source = source;
            String declared = source.mediaType();
            String detected = source instanceof BytesSource b ? MediaType.detectMediaType(b.data()) : null;
            this.mediaType = declared != null ? declared : (detected != null ? detected : OCTET_STREAM);
            this.kind = kindOf(this.mediaType);
            this.info = o.info();
            this.expiresAt = source instanceof UrlSource u ? u.expiresAt() : null;
            this.nativeMetadata = o.nativeMetadata();
            this.headers = source instanceof UrlSource ? o.headers() : null;
            this.middleware = source instanceof UrlSource ? o.middleware() : null;
        }

        public Source source() {
            return source;
        }

        public String mediaType() {
            return mediaType;
        }

        public Kind kind() {
            return kind;
        }

        public Info info() {
            return info;
        }

        public Long expiresAt() {
            return expiresAt;
        }

        public Object nativeMetadata() {
            return nativeMetadata;
        }

        public Map<String, String> headers() {
            return headers;
        }

        public Object middleware() {
            return middleware;
        }

        /** Inline payload without effects, for protocols that embed base64 or data URLs directly; null for url and ref. */
        public Inline inline() {
            if (!(source instanceof BytesSource) && !(source instanceof Base64Source)) return null;
            String base64 = source instanceof Base64Source b ? b.data() : base64Of(bytesOfInline());
            String mime = mediaType.toLowerCase(Locale.ROOT);
            return new Inline(mime, base64, "data:" + mime + ";base64," + base64);
        }

        private byte[] bytesOfInline() {
            return ((BytesSource) source).data();
        }

        private String base64Of(byte[] data) {
            if (cachedBase64 == null) cachedBase64 = Base64.getEncoder().encodeToString(data);
            return cachedBase64;
        }

        /** Decoded payload; downloads {@code url} sources through the installed downloader and caches the result. */
        public Effect<byte[], AIError> bytes() {
            return Effect.suspend(() -> {
                if (source instanceof BytesSource b) return Effect.succeed(b.data());
                if (cachedBytes != null) return Effect.succeed(cachedBytes);
                if (source instanceof RefSource r)
                    return Effect.fail(invalid("Cannot materialize provider ref " + r.provider() + ":" + r.id(), null));
                if (source instanceof Base64Source b64) {
                    byte[] decoded;
                    try {
                        decoded = Base64.getDecoder().decode(b64.data());
                    } catch (IllegalArgumentException e) {
                        return Effect.fail(invalid("Media asset contains invalid base64 data", e));
                    }
                    cachedBytes = decoded;
                    return Effect.succeed(decoded);
                }
                UrlSource u = (UrlSource) source;
                Downloader current = downloader;
                if (current == null)
                    return Effect.fail(invalid(
                            "url download needs the request executor (route/executor, m10-ai-02); not installed", null));
                return current.download(u, headers, middleware).map(data -> {
                    cachedBytes = data;
                    return data;
                });
            });
        }

        /**
         * The payload as a byte stream. Upstream streams url downloads without buffering; here the stream is one chunk
         * from {@link #bytes()} (see the status notes).
         */
        public Stream<byte[], AIError> stream() {
            return Stream.fromEffect(bytes());
        }

        /** Base64 of the payload. */
        public Effect<String, AIError> base64() {
            return Effect.suspend(() -> {
                if (source instanceof Base64Source b) return Effect.succeed(b.data());
                if (cachedBase64 != null) return Effect.succeed(cachedBase64);
                return bytes().map(this::base64Of);
            });
        }

        /** A data URL of the payload, typed with the asset's media type. */
        public Effect<String, AIError> dataUrl() {
            return base64().map(data -> "data:" + mediaType + ";base64," + data);
        }

        /** JSON form with {@code bytes} sources as base64; transient header and middleware data stays out. */
        public Map<String, Object> toJSON() {
            var src = new LinkedHashMap<String, Object>();
            src.put("type", source.type());
            if (source instanceof BytesSource b) {
                src.put("data", Base64.getEncoder().encodeToString(b.data()));
                src.put("mediaType", b.mediaType());
            } else if (source instanceof Base64Source b) {
                src.put("data", b.data());
                src.put("mediaType", b.mediaType());
            } else if (source instanceof UrlSource u) {
                src.put("url", u.url());
                src.put("mediaType", u.mediaType());
                src.put("expiresAt", u.expiresAt());
            } else if (source instanceof RefSource r) {
                src.put("provider", r.provider());
                src.put("id", r.id());
                src.put("mediaType", r.mediaType());
            }
            var out = new LinkedHashMap<String, Object>();
            out.put("source", src);
            out.put("info", info);
            out.put("native", nativeMetadata);
            return out;
        }

        /** Pull {@code url} sources into owned bytes before the URL expires; inline sources return themselves. */
        public Effect<Asset, AIError> materialize() {
            if (source instanceof BytesSource || source instanceof Base64Source) return Effect.succeed(this);
            return bytes().map(data -> Media.bytes(data, source.mediaType(), new AssetOptions(info, nativeMetadata, null, null)));
        }
    }

    // ---------------------------------------------------------------------------
    // Constructors
    // ---------------------------------------------------------------------------

    public static Asset from(Source source, AssetOptions options) {
        return new Asset(source, options);
    }

    public static Asset bytes(byte[] data, String mediaType, AssetOptions options) {
        String type = mediaType != null ? mediaType : detectOr(data, OCTET_STREAM);
        return from(new BytesSource(data, type), options);
    }

    private static String detectOr(byte[] data, String fallback) {
        String detected = MediaType.detectMediaType(data);
        return detected != null ? detected : fallback;
    }

    public static Asset base64(String data, String mediaType, AssetOptions options) {
        return from(new Base64Source(data, mediaType), options);
    }

    public static Asset url(String value, String mediaType, AssetOptions options) {
        return from(new UrlSource(value, mediaType, null), options);
    }

    public static Asset ref(String provider, String id, String mediaType, AssetOptions options) {
        return from(new RefSource(provider, id, mediaType), options);
    }

    private static final Pattern DATA_URL = Pattern.compile(
            "^data:([^;,]+)(?:;[^,]*)*;base64,(.*)$", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    /** Parse a {@code data:<mime>;base64,<data>} URL, or null when the value is not a base64 data URL. */
    public static Asset parseDataUrl(String value, AssetOptions options) {
        Matcher match = DATA_URL.matcher(value);
        return match.matches() ? base64(match.group(2), match.group(1), options) : null;
    }

    /** Parse a data URL, throwing a typed invalid request when it is malformed. */
    public static Asset fromDataUrl(String dataUrl, AssetOptions options) {
        Asset asset = parseDataUrl(dataUrl, options);
        if (asset == null) throw invalidOf("Media data URLs must contain a MIME type and base64 data");
        return asset;
    }

    /** Normalize input into an image asset; throws when it is known not to be an image. */
    public static Asset image(Object input, String mediaType) {
        Asset asset = make(input, mediaType);
        if (!isImageAsset(asset)) throw invalidOf("expected an image, got " + asset.mediaType());
        return asset;
    }

    /**
     * An image, or a URL or provider file reference whose type it doesn't state (the provider checks it itself). A
     * known video, audio or document is rejected.
     */
    public static boolean isImageAsset(Asset asset) {
        boolean unstated = (asset.source() instanceof UrlSource || asset.source() instanceof RefSource)
                && asset.source().mediaType() == null;
        return asset.kind() == Kind.IMAGE || unstated;
    }

    private static final Pattern BASE64 = Pattern.compile("^[A-Za-z0-9+/\\-_\\s]*={0,2}\\s*$");

    /**
     * Normalize file input into an asset. Input is an {@link Asset}, bytes, a {@link ByteBuffer} (array buffer), a
     * {@link URI}, or a string holding a data URL, an http(s) URL or base64. Assets pass through unchanged.
     */
    public static Asset make(Object input, String mediaType) {
        if (input instanceof Asset a) return a;
        if (input instanceof ByteBuffer buffer) {
            byte[] copy = new byte[buffer.remaining()];
            buffer.duplicate().get(copy);
            return make(copy, mediaType);
        }
        if (input instanceof byte[] data) return bytes(data, mediaType != null ? mediaType : requireMediaType(MediaType.detectMediaType(data)), null);
        String value = input instanceof URI uri ? uri.toString() : (String) input;
        if (value.regionMatches(true, 0, "data:", 0, 5)) {
            Matcher match = DATA_URL.matcher(value);
            if (!match.matches()) throw invalidOf("Media data URLs must contain a MIME type and base64 data");
            return base64(match.group(2), mediaType != null ? mediaType : match.group(1), null);
        }
        if (input instanceof URI || Pattern.compile("^https?://", Pattern.CASE_INSENSITIVE).matcher(value).find()) {
            return url(value, mediaType, null);
        }
        if (!BASE64.matcher(value).matches()) {
            throw invalidOf(
                    "Media strings must be base64, a data URL or an http(s) URL; read files with Media.file");
        }
        return base64(value, mediaType != null ? mediaType : requireMediaType(sniffBase64(value)), null);
    }

    // 64 characters decode to 48 bytes, enough for every signature detectMediaType reads.
    private static String sniffBase64(String value) {
        String head = value.length() > 64 ? value.substring(0, 64) : value;
        try {
            return MediaType.detectMediaType(Base64.getDecoder().decode(head));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String requireMediaType(String detected) {
        if (detected == null) {
            throw invalidOf("Media data needs a mediaType because its type cannot be detected");
        }
        return detected;
    }

    /** Read a file and sniff its media type from magic bytes, then the extension. */
    public static Effect<Asset, AIError> file(String path, AssetOptions options) {
        return Effect.suspend(() -> {
            byte[] data;
            try {
                data = Files.readAllBytes(Path.of(path));
            } catch (java.io.IOException e) {
                return Effect.fail(invalid("Failed to read media file " + path, e));
            }
            return Effect.succeed(bytes(data, MediaType.fileMediaType(data, path), options));
        });
    }

    /**
     * Write an asset's bytes to {@code path} through a temporary file next to it, which replaces the target only once
     * the payload is complete, so a failed download leaves an existing file as it was.
     */
    public static Effect<Void, AIError> write(Asset asset, String path) {
        return asset.bytes().flatMap(data -> Effect.suspend(() -> {
            Path target = Path.of(path);
            Path temporary = target.resolveSibling(target.getFileName() + "." + UUID.randomUUID() + ".tmp");
            try {
                Files.write(temporary, data);
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
                return Effect.succeed((Void) null);
            } catch (java.io.IOException e) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (java.io.IOException ignored) {
                    // best effort cleanup
                }
                return Effect.fail(invalid("Failed to write media file " + path, e));
            }
        }));
    }

    /** UTF-8 bytes of a string, for callers that build media payloads from text. */
    public static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
