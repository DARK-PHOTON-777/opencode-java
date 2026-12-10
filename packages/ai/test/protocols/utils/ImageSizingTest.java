package opencode.ai.protocols.utils;

import static effect4j.test.Expect.expect;

import java.util.List;
import opencode.ai.protocols.utils.ImageSizing.Limits;
import opencode.ai.protocols.utils.ImageSizing.Shape;
import opencode.ai.protocols.utils.ImageSizing.Size;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Mirrors test/image-sizing.test.ts (4 cases). */
class ImageSizingTest {

    static final Limits GPT_IMAGE_2 = new Limits(16, null, 3840.0, 655_360.0, 8_294_400.0, 3.0);
    static final List<Size> STANDARD = List.of(new Size(1024, 1024), new Size(1536, 1024), new Size(1024, 1536));

    @Nested
    @DisplayName("ImageSizing")
    class ImageSizingSuite {

        @Test
        @DisplayName("fits an aspect ratio at a resolution tier")
        void fitsAnAspectRatioAtAResolutionTier() {
            expect(ImageSizing.fit(new Shape(null, null), Limits.multipleOf(16))).toEqual(new Size(1024, 1024));
            expect(ImageSizing.fit(new Shape("16:9", null), GPT_IMAGE_2)).toEqual(new Size(1360, 768));
            expect(ImageSizing.fit(new Shape("9:16", "2K"), GPT_IMAGE_2)).toEqual(new Size(1536, 2736));
            expect(ImageSizing.fit(new Shape("1:1", "0.5K"), Limits.multipleOf(16))).toEqual(new Size(512, 512));
        }

        @Test
        @DisplayName("stays within the provider's limits")
        void staysWithinTheProvidersLimits() {
            expect(ImageSizing.fit(new Shape("16:9", "4K"), GPT_IMAGE_2)).toEqual(new Size(3840, 2160));
            expect(ImageSizing.fit(new Shape("1:1", "4K"), GPT_IMAGE_2)).toEqual(new Size(2880, 2880));
            expect(ImageSizing.fit(new Shape("1:1", "0.5K"), GPT_IMAGE_2)).toEqual(new Size(816, 816));
            expect(ImageSizing.fit(new Shape("4:1", null), GPT_IMAGE_2)).toEqual(new Size(1776, 592));
            expect(ImageSizing.fit(new Shape("16:9", "2K"),
                    new Limits(16, null, null, null, 2048.0 * 2048, null))).toEqual(new Size(2720, 1536));
            expect(ImageSizing.fit(new Shape("16:9", null),
                    new Limits(32, 1024.0, 2048.0, null, null, null))).toEqual(new Size(1824, 1024));
        }

        @Test
        @DisplayName("picks the nearest listed size by aspect, then by pixel count")
        void picksTheNearestListedSizeByAspectThenByPixelCount() {
            expect(ImageSizing.nearest(new Shape("16:9", null), STANDARD)).toEqual(new Size(1536, 1024));
            expect(ImageSizing.nearest(new Shape("3:4", null), STANDARD)).toEqual(new Size(1024, 1536));
            expect(ImageSizing.nearest(new Shape(null, "0.5K"),
                    List.of(new Size(256, 256), new Size(512, 512), new Size(1024, 1024)))).toEqual(new Size(512, 512));
        }
    }
}
