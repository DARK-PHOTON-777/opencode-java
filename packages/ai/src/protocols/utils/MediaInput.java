package opencode.ai.protocols.utils;

// Port of ai/src/protocols/utils/media-input.ts (`export * as MediaInput`).
//
// Owned bytes for multipart uploads, decoded base64 outputs, and the multipart/query builders shared by the media
// protocols. FormData has no JDK equivalent here: {@link Form} is the multipart value the route sends.

import effect4j.Effect;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import opencode.ai.Media;
import opencode.ai.protocols.Shared;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Options;
import opencode.util.Base64;

public final class MediaInput {
    private MediaInput() {}

    /** An error constructor: {@code invalid(message, cause?)}; a null cause is upstream's omitted argument. */
    @FunctionalInterface
    public interface Invalid {
        AIError apply(String message, Object cause);
    }

    /** One image of an OpenAI-shaped {@code data} array: {@code b64_json}, a {@code url}, or both. */
    public record ImageItem(String b64Json, String url) {}

    /** A {@code Blob}: owned bytes with a media type. */
    public record Blob(byte[] data, String mediaType) {}

    /** One multipart part: a text field, or a file with its filename. */
    public record Part(String name, String value, Blob blob, String filename) {}

    /** Multipart form data (upstream {@code FormData}): text fields and files in append order. */
    public static final class Form {
        private final List<Part> parts = new ArrayList<>();

        public void appendText(String name, String value) {
            parts.add(new Part(name, value, null, null));
        }

        public void appendBlob(String name, Blob blob, String filename) {
            parts.add(new Part(name, null, blob, filename));
        }

        public List<Part> parts() {
            return List.copyOf(parts);
        }
    }

    /** Owned bytes for multipart uploads; decodes {@code base64} sources and rejects remote sources. */
    public static Effect<byte[], AIError> inlineBytes(String route, Media.Asset asset) {
        if (asset.source() instanceof Media.BytesSource b) return Effect.succeed(b.data());
        Media.Inline inline = asset.inline();
        if (inline == null) return Effect.fail(Shared.inlineRequired(route, asset));
        try {
            return Effect.succeed(Base64.base64ToBytes(inline.base64()));
        } catch (IllegalArgumentException cause) {
            return Effect.fail(Shared.invalidRequest(route + " media contains invalid base64 data", cause));
        }
    }

    /** Copied because upstream's {@code BlobPart} requires a plain {@code ArrayBuffer}; Java arrays are copied here too. */
    public static Blob blob(byte[] data, String mediaType) {
        return new Blob(data.clone(), mediaType);
    }

    private static boolean isScalar(Object value) {
        return value instanceof String || value instanceof Number || value instanceof Boolean;
    }

    private static boolean isScalarOrScalarList(Object value) {
        if (isScalar(value)) return true;
        if (!(value instanceof List<?> list)) return false;
        return list.stream().allMatch(MediaInput::isScalar);
    }

    /**
     * Query parameters: undefined values drop out, and any other non-scalar value fails. A scalar list becomes repeated
     * parameters, each as text.
     */
    public static Effect<Map<String, Object>, AIError> query(String route, Map<String, Object> values) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            if (entry.getValue() == null) continue;
            if (!isScalarOrScalarList(entry.getValue()))
                return Effect.fail(Shared.invalidRequest(
                        route + " cannot send \"" + entry.getKey() + "\" as a query parameter"));
            if (entry.getValue() instanceof List<?> list) {
                List<String> texts = new ArrayList<>();
                for (Object item : list) texts.add(scalarText(item));
                out.put(entry.getKey(), texts);
            } else {
                out.put(entry.getKey(), scalarText(entry.getValue()));
            }
        }
        return Effect.succeed(out);
    }

    /**
     * Provider file handle when the ref belongs to this provider; refs from other providers are never forwarded.
     * Null when there is none.
     */
    public static String refID(Media.Asset asset, String provider) {
        return asset.source() instanceof Media.RefSource r && r.provider().equals(provider) ? r.id() : null;
    }

    /**
     * Decode a provider's base64 output once into an owned {@code bytes} asset, sniffing the type when it is not
     * declared.
     */
    public static Effect<Media.Asset, AIError> decodedAsset(Invalid invalid, String label, String data,
            String mediaType, Media.AssetOptions options) {
        byte[] bytes;
        try {
            bytes = Base64.base64ToBytes(data);
        } catch (IllegalArgumentException cause) {
            return Effect.fail(invalid.apply(label + " contains invalid base64 data", cause));
        }
        return Effect.succeed(Media.bytes(bytes, mediaType, options));
    }

    /**
     * One image of an OpenAI-shaped {@code data} array, which carries {@code b64_json}, a {@code url}, or both.
     * {@code b64_json} wins; a {@code data:} URL decodes inline with its own media type, and any other URL stays a URL
     * asset for the caller to download.
     */
    public static Effect<Media.Asset, AIError> imageOutput(Invalid invalid, String label, ImageItem item,
            String mediaType, Media.AssetOptions options) {
        if (notEmpty(item.b64Json())) return decodedAsset(invalid, label, item.b64Json(), mediaType, options);
        if (item.url() != null && item.url().startsWith("data:")) {
            Media.Asset asset = Media.parseDataUrl(item.url(), options);
            return asset == null
                    ? Effect.fail(invalid.apply(label + " has an invalid data URL", null))
                    : Effect.succeed(asset);
        }
        if (notEmpty(item.url())) return Effect.succeed(Media.url(item.url(), mediaType, options));
        return Effect.fail(invalid.apply(label + " has neither image data nor a URL", null));
    }

    private static boolean notEmpty(String value) {
        return value != null && !value.isEmpty();
    }

    /**
     * Append multipart text fields: strings as-is, other values as JSON, or scalar arrays as one part per item with
     * {@code repeatArrays} ({@code "key[]"} or {@code "key"}). {@code overlay} keys in {@code reserved} are dropped so
     * {@code http.body} cannot replace route-owned fields. Null values are absent (upstream {@code undefined}).
     */
    public static void appendFields(Form form, Map<String, Object> fields, Map<String, Object> overlay,
            Set<String> reserved, String repeatArrays) {
        Map<String, Object> filtered = new LinkedHashMap<>();
        if (overlay != null) {
            for (Map.Entry<String, Object> entry : overlay.entrySet()) {
                if (!reserved.contains(entry.getKey())) filtered.put(entry.getKey(), entry.getValue());
            }
        }
        Map<String, Object> merged = Options.mergeJsonRecords(fields, filtered);
        if (merged == null) return;
        for (Map.Entry<String, Object> entry : merged.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (value == null) continue;
            if (value instanceof List<?> list && list.stream().allMatch(MediaInput::isScalar) && repeatArrays != null) {
                for (Object item : list) {
                    form.appendText("key[]".equals(repeatArrays) ? key + "[]" : key, scalarText(item));
                }
                continue;
            }
            form.appendText(key, value instanceof String s ? s : Shared.encodeJson(value));
        }
    }

    /** JavaScript {@code String(value)} for a scalar: integral numbers print without a fraction. */
    static String scalarText(Object value) {
        if (value instanceof Double d && d == Math.rint(d) && !Double.isInfinite(d)) return String.valueOf((long) (double) d);
        if (value instanceof Float f && f == Math.rint(f) && !Float.isInfinite(f)) return String.valueOf((long) (float) f);
        return String.valueOf(value);
    }
}
