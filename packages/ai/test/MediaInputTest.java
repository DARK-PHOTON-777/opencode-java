package opencode.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.net.URI;
import java.nio.ByteBuffer;
import java.util.Base64;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Mirrors test/media-input.test.ts (11 cases: 8 for Media.make, 3 for plain file input). */
class MediaInputTest {

    static final byte[] PNG = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 0};
    static final String PNG_BASE64 = Base64.getEncoder().encodeToString(PNG);
    static final byte[] UNKNOWN = {1, 2, 3};

    @Nested
    @DisplayName("Media.make")
    class Make {

        @Test
        @DisplayName("passes assets through")
        void passesAssetsThrough() {
            var asset = Media.url("https://example.test/a.png", null, null);
            assertThat(Media.make(asset, null)).isSameAs(asset);
        }

        @Test
        @DisplayName("sniffs bytes and array buffers")
        void sniffsBytesAndArrayBuffers() {
            assertThat(Media.make(PNG, null).source()).isEqualTo(new Media.BytesSource(PNG, "image/png"));
            assertThat(Media.make(ByteBuffer.wrap(PNG.clone()), null).source())
                    .isEqualTo(new Media.BytesSource(PNG, "image/png"));
            assertThat(Media.make(UNKNOWN, "application/x-thing").mediaType()).isEqualTo("application/x-thing");
        }

        @Test
        @DisplayName("reads the media type from data URLs")
        void readsMediaTypeFromDataUrls() {
            assertThat(Media.make("data:image/png;base64," + PNG_BASE64, null).source())
                    .isEqualTo(new Media.Base64Source(PNG_BASE64, "image/png"));
            assertThat(Media.make(URI.create("data:image/webp;base64," + PNG_BASE64), null).mediaType())
                    .isEqualTo("image/webp");
        }

        @Test
        @DisplayName("keeps http(s) and other URLs as url sources")
        void keepsUrlsAsUrlSources() {
            assertThat(Media.make("https://example.test/a.png", "image/png").source())
                    .isEqualTo(new Media.UrlSource("https://example.test/a.png", "image/png", null));
            assertThat(Media.make(URI.create("gs://bucket/a.pdf"), null).source())
                    .isEqualTo(new Media.UrlSource("gs://bucket/a.pdf", null, null));
        }

        @Test
        @DisplayName("treats other strings as base64")
        void treatsOtherStringsAsBase64() {
            assertThat(Media.make(PNG_BASE64, null).source())
                    .isEqualTo(new Media.Base64Source(PNG_BASE64, "image/png"));
            assertThat(Media.make("AQID", "application/pdf").mediaType()).isEqualTo("application/pdf");
        }

        @Test
        @DisplayName("requires a mediaType when the type cannot be detected")
        void requiresMediaTypeWhenUndetectable() {
            assertThat(catchThrowable(() -> Media.make(UNKNOWN, null))).isInstanceOf(Media.Invalid.class);
            assertThat(catchThrowable(() -> Media.make("AQID", null))).isInstanceOf(Media.Invalid.class);
            assertThat(catchThrowable(() -> Media.make("data:text/plain,hello", null))).isInstanceOf(Media.Invalid.class);
        }

        @Test
        @DisplayName("rejects strings that are not base64")
        void rejectsStringsThatAreNotBase64() {
            var error = catchThrowable(() -> Media.make("./photo.png", "image/png"));
            assertThat(error).isInstanceOf(Media.Invalid.class);
            assertThat(error.getMessage()).contains("Media.file");
        }

        @Test
        @DisplayName("matches the data URL scheme in any case")
        void matchesDataUrlSchemeInAnyCase() {
            assertThat(Media.make("DATA:image/png;base64," + PNG_BASE64, null).mediaType()).isEqualTo("image/png");
        }
    }

    @Nested
    @DisplayName("plain file input")
    class PlainFileInput {

        @Test
        @DisplayName("request media parts accept plain data")
        @Disabled("needs: packages/ai/src/providers/openai.ts, route/client.ts (ai.request) and schema MediaPart")
        void requestMediaPartsAcceptPlainData() {}

        @Test
        @DisplayName("image edit inputs accept plain data")
        @Disabled("needs: packages/ai/src/providers/openai.ts (image model) and ai.image.request")
        void imageEditInputsAcceptPlainData() {}

        @Test
        @DisplayName("decision media parts accept plain data")
        @Disabled("needs: packages/ai/src/providers/opencode.ts (decision model) and ai.decision.request")
        void decisionMediaPartsAcceptPlainData() {}
    }
}
