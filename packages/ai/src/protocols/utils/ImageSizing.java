package opencode.ai.protocols.utils;

// Port of ai/src/protocols/utils/image-sizing.ts (`export * as ImageSizing`).
//
// Free width and height from an aspect ratio and a resolution tier, within a provider's limits.

import effect4j.Effect;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import opencode.ai.route.MediaProtocol;
import opencode.ai.schema.Errors.AIError;

public final class ImageSizing {
    private ImageSizing() {}

    /** A pixel size. */
    public record Size(double width, double height) {}

    /** The shared {@code aspect} and {@code resolution} fields of an image request; either may be null. */
    public record Shape(String aspect, String resolution) {}

    /**
     * What a provider accepts for free width and height. {@code maxRatio} is long edge over short edge; null fields are
     * unbounded (or zero for the minimums).
     */
    public record Limits(double multiple, Double minEdge, Double maxEdge, Double minPixels, Double maxPixels,
            Double maxRatio) {

        /** Limits with only a {@code multiple}. */
        public static Limits multipleOf(double multiple) {
            return new Limits(multiple, null, null, null, null, null);
        }
    }

    public static boolean isRequested(Shape shape) {
        return shape.aspect() != null || shape.resolution() != null;
    }

    /** {@code 1K} is 1, {@code 2K} is 2, {@code 0.5K} is 0.5; anything else is not a tier (null). */
    public static Double tier(String resolution) {
        if (resolution == null) return null;
        java.util.regex.Matcher match = java.util.regex.Pattern.compile("^(\\d+(?:\\.\\d+)?)k$",
                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(resolution);
        return match.matches() ? Double.parseDouble(match.group(1)) : null;
    }

    /** Free width and height: the tier sets the pixel count (`1K` is about 1024²), the aspect sets the proportions. */
    public static Size fit(Shape shape, Limits limits) {
        double maxRatio = limits.maxRatio() == null ? Double.POSITIVE_INFINITY : limits.maxRatio();
        double ratio = Math.min(maxRatio, Math.max(1 / maxRatio, aspectRatio(shape)));
        double area = targetPixels(shape);
        double width = Math.sqrt(area * ratio);
        double height = Math.sqrt(area / ratio);
        double up = Math.max(
                orZero(limits.minEdge()) / Math.min(width, height),
                Math.sqrt(orZero(limits.minPixels()) / area));
        double scaled = Math.max(1, up);
        double down = Math.min(
                orInfinity(limits.maxEdge()) / (Math.max(width, height) * scaled),
                Math.sqrt(orInfinity(limits.maxPixels()) / area) / scaled);
        // Round away from a limit the size reached, including one it lands on exactly, so it never crosses it.
        double factor = Math.min(1, down);
        return new Size(snap(width, scaled, factor, down, up, limits.multiple()),
                snap(height, scaled, factor, down, up, limits.multiple()));
    }

    private static double snap(double edge, double scaled, double factor, double down, double up, double multiple) {
        double value = toFixed(edge * scaled * factor / multiple, 6);
        double rounded = down <= 1 ? Math.floor(value) : up >= 1 ? Math.ceil(value) : jsRound(value);
        return Math.max(multiple, rounded * multiple);
    }

    /** The listed size closest to the shape: nearest aspect ratio first, then nearest pixel count. */
    public static Size nearest(Shape shape, List<Size> sizes) {
        double ratio = Math.log(aspectRatio(shape));
        double area = Math.log(targetPixels(shape));
        Size best = sizes.get(0);
        for (Size size : sizes) {
            double[] sizeDistance = distance(size, ratio, area);
            double[] bestDistance = distance(best, ratio, area);
            if (Math.abs(sizeDistance[0] - bestDistance[0]) > 1e-9) {
                if (sizeDistance[0] < bestDistance[0]) best = size;
            } else if (sizeDistance[1] < bestDistance[1]) {
                best = size;
            }
        }
        return best;
    }

    private static double[] distance(Size size, double ratio, double area) {
        return new double[] {
            Math.abs(Math.log(size.width() / size.height()) - ratio),
            Math.abs(Math.log(size.width() * size.height()) - area)
        };
    }

    /**
     * Free width and height that must honor the shape; a size that misses it fails. Resolves to null when the shape
     * requests nothing (upstream {@code undefined}).
     */
    public static Effect<Size, AIError> exact(MediaProtocol.Identity route, Shape shape, Limits limits) {
        if (!isRequested(shape)) return Effect.succeed(null);
        Size size = fit(shape, limits);
        String requested = missed(shape, size);
        if (requested == null) return Effect.succeed(size);
        return Effect.fail(route.unsupported(
                shape.resolution() == null ? "media.aspect" : "media.resolution",
                route.name() + " can't render " + requested + "; the closest size it takes is " + describe(size)
                        + ". Change aspect or resolution, or set the size in native"));
    }

    /** A size more than 2% off the requested aspect or more than √2 per edge off the requested tier; null when it fits. */
    private static String missed(Shape shape, Size size) {
        boolean aspectMissed = shape.aspect() != null
                && Math.abs(Math.log(size.width() / size.height() / aspectRatio(shape))) > 0.02;
        Double requestedTier = shape.resolution() == null ? null : tier(shape.resolution());
        boolean resolutionMissed = shape.resolution() != null && (requestedTier == null
                || Math.abs(Math.log(Math.sqrt(size.width() * size.height()) / (requestedTier * 1024)) / Math.log(2))
                        > 0.5);
        if (!aspectMissed && !resolutionMissed) return null;
        List<String> parts = new java.util.ArrayList<>();
        if (shape.aspect() != null) parts.add(shape.aspect());
        if (shape.resolution() != null) parts.add(shape.resolution());
        return String.join(" at ", parts);
    }

    private static double aspectRatio(Shape shape) {
        String aspect = shape.aspect() == null ? "1:1" : shape.aspect();
        String[] parts = aspect.split(":", -1);
        return Double.parseDouble(parts[0].trim()) / Double.parseDouble(parts[1].trim());
    }

    private static double targetPixels(Shape shape) {
        Double tier = tier(shape.resolution() == null ? "1K" : shape.resolution());
        double edge = (tier == null ? 1 : tier) * 1024;
        return edge * edge;
    }

    private static String describe(Size size) {
        double divisor = gcd(size.width(), size.height());
        double width = size.width() / divisor;
        double height = size.height() / divisor;
        String ratio = width <= 32 && height <= 32
                ? num(width) + ":" + num(height)
                : toFixed(size.width() / size.height(), 2) + ":1";
        return num(size.width()) + "x" + num(size.height()) + " (" + ratio + ")";
    }

    private static double gcd(double a, double b) {
        return b == 0 ? a : gcd(b, a % b);
    }

    private static double orZero(Double value) {
        return value == null ? 0 : value;
    }

    private static double orInfinity(Double value) {
        return value == null ? Double.POSITIVE_INFINITY : value;
    }

    /** JavaScript {@code Math.round}: halves round toward positive infinity. */
    private static double jsRound(double value) {
        return Math.floor(value + 0.5);
    }

    /** JavaScript {@code Number(x.toFixed(digits))}: the exact binary value rounded half up to {@code digits}. */
    static double toFixed(double value, int digits) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return value;
        return new BigDecimal(value).setScale(digits, RoundingMode.HALF_UP).doubleValue();
    }

    /** A JavaScript number rendered in string form: integers without a fraction. */
    private static String num(double value) {
        if (value == Math.rint(value) && !Double.isInfinite(value)) return String.valueOf((long) value);
        return String.valueOf(value);
    }
}
