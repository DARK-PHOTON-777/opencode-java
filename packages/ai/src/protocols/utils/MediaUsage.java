package opencode.ai.protocols.utils;

// Helpers for building the typed `Usage` record from media-protocol token counts. Upstream's `ProviderShared.tokenFlow`
// returns an object; the Java `Usage` record types its `image` and `audio` fields, so these build those records with the
// same rules: a count of zero or less, or none, is no meter, and a flow with no meter at all is absent.

import java.util.Map;
import opencode.ai.schema.Events.AudioMeter;
import opencode.ai.schema.Events.AudioUsage;
import opencode.ai.schema.Events.Experimental;
import opencode.ai.schema.Events.ImageMeter;
import opencode.ai.schema.Events.ImageUsage;
import opencode.ai.schema.Events.Usage;

public final class MediaUsage {
    private MediaUsage() {}

    /** A usage record with the given fields and every other field absent. */
    public static Usage of(Double inputTokens, Double outputTokens, Double totalTokens, ImageUsage image,
            AudioUsage audio, Experimental experimental, Map<String, Map<String, Object>> nativeMap) {
        return new Usage(null, inputTokens, outputTokens, null, null, null, null, totalTokens, null, image, audio, null,
                experimental, null, nativeMap);
    }

    /** Upstream {@code tokenFlow(input, output)} for an image flow; null when neither side has tokens. */
    public static ImageUsage imageFlow(Integer input, Integer output) {
        ImageMeter in = input == null || input <= 0 ? null : new ImageMeter((double) input, null, null);
        ImageMeter out = output == null || output <= 0 ? null : new ImageMeter((double) output, null, null);
        return in == null && out == null ? null : new ImageUsage(in, out);
    }

    /** Upstream {@code tokenFlow(input, output)} for an audio flow; null when neither side has tokens. */
    public static AudioUsage audioFlow(Integer input, Integer output) {
        AudioMeter in = input == null || input <= 0 ? null : new AudioMeter((double) input, null);
        AudioMeter out = output == null || output <= 0 ? null : new AudioMeter((double) output, null);
        return in == null && out == null ? null : new AudioUsage(in, out);
    }

    /** Upstream {@code Usage.make} input for a duration-billed audio flow: {@code audio: { input: { seconds } }}. */
    public static AudioUsage audioSeconds(double seconds) {
        return new AudioUsage(new AudioMeter(null, seconds), null);
    }

    /** Upstream {@code dbl(n)}: an integer count as a double, null stays null. */
    public static Double dbl(Integer value) {
        return value == null ? null : value.doubleValue();
    }
}
