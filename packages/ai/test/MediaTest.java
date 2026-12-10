package opencode.ai;

import static org.assertj.core.api.Assertions.assertThat;

import effect4j.Exit;
import effect4j.Tagged;
import effect4j.test.T;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import opencode.ai.Media.Asset;
import opencode.ai.Media.UrlSource;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.utils.MediaType;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Mirrors test/media.test.ts (12 cases, describe "Media"). */
@DisplayName("Media")
class MediaTest {

    static final byte[] PNG = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 0};
    static final byte[] JPEG = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xe0, 0, 0};
    static final byte[] GIF = {0x47, 0x49, 0x46, 0x38, 0x39, 0x61};
    static final byte[] WEBP = {0x52, 0x49, 0x46, 0x46, 0, 0, 0, 0, 0x57, 0x45, 0x42, 0x50};
    static final byte[] PDF = {0x25, 0x50, 0x44, 0x46, 0x2d, 0x31};

    static byte[] hex(String hex) {
        return HexFormat.of().parseHex(hex);
    }

    static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    static String tagOf(AIError error) {
        return ((Tagged) error.reason())._tag();
    }

    static AIError failure(effect4j.Effect<?, AIError> effect) {
        Exit<?, AIError> exit = T.exit(effect);
        assertThat(exit).isInstanceOf(Exit.Failure.class);
        return ((Exit.Failure<?, AIError>) exit).error();
    }

    @Test
    @DisplayName("round-trips every source through Media.from(asset.source)")
    void roundTripsEverySource() {
        var assets = List.of(
                Media.bytes(PNG, null, null),
                Media.base64("AQID", "image/png", null),
                Media.from(new UrlSource("https://example.test/a.png", "image/png", 123L), null),
                Media.ref("openai", "file_123", "image/webp", null));
        for (Asset asset : assets) {
            Asset copy = Media.from(asset.source(), null);
            assertThat(copy.source()).isEqualTo(asset.source());
            assertThat(copy.mediaType()).isEqualTo(asset.mediaType());
            assertThat(copy.kind()).isEqualTo(asset.kind());
            assertThat(copy.expiresAt()).isEqualTo(asset.expiresAt());
        }
        assertThat(assets.stream().map(Asset::kind).toList())
                .containsExactly(Media.Kind.IMAGE, Media.Kind.IMAGE, Media.Kind.IMAGE, Media.Kind.IMAGE);
        assertThat(Media.url("https://example.test/unknown", null, null).mediaType()).isEqualTo("application/octet-stream");
        assertThat(Media.url("https://example.test/unknown", null, null).kind()).isEqualTo(Media.Kind.OTHER);
        assertThat(Media.base64("AQID", "application/pdf", null).kind()).isEqualTo(Media.Kind.DOCUMENT);
        assertThat(Media.base64("AQID", "video/mp4", null).kind()).isEqualTo(Media.Kind.VIDEO);
        assertThat(Media.base64("AQID", "audio/wav", null).kind()).isEqualTo(Media.Kind.AUDIO);
    }

    @Test
    @DisplayName("rejects local file references as request errors without breaking construction or decoding")
    @Disabled("needs: packages/ai/src/route/client.ts (compileRequest), providers/openai, schema Message/MediaPart and Media.AssetSchema decoding")
    void rejectsLocalFileReferences() {}

    @Test
    @DisplayName("parses data URLs and rejects malformed ones")
    void parsesDataUrls() {
        Asset asset = Media.fromDataUrl("data:image/jpeg;base64,/9j/", null);
        assertThat(asset.source()).isEqualTo(new Media.Base64Source("/9j/", "image/jpeg"));
        assertThat(asset.mediaType()).isEqualTo("image/jpeg");
        assertThat(Media.fromDataUrl("data:text/plain;charset=utf-8;base64,aGk=", null).source())
                .isEqualTo(new Media.Base64Source("aGk=", "text/plain"));
        Throwable missingMime = Assertions.catchThrowable(() -> Media.fromDataUrl("https://example.test/a.png", null));
        assertThat(missingMime).isInstanceOf(Media.Invalid.class);
        assertThat(missingMime.getMessage()).contains("Media data URLs must contain a MIME type and base64 data");
        assertThat(Assertions.catchThrowable(() -> Media.fromDataUrl("data:image/png,rawtext", null)))
                .isInstanceOf(Media.Invalid.class);
    }

    @Test
    @DisplayName("detects media types from magic bytes")
    void detectsMediaTypesFromMagicBytes() {
        assertThat(MediaType.detectMediaType(PNG)).isEqualTo("image/png");
        assertThat(MediaType.detectMediaType(JPEG)).isEqualTo("image/jpeg");
        assertThat(MediaType.detectMediaType(GIF)).isEqualTo("image/gif");
        assertThat(MediaType.detectMediaType(WEBP)).isEqualTo("image/webp");
        assertThat(MediaType.detectMediaType(PDF)).isEqualTo("application/pdf");
        assertThat(MediaType.detectMediaType(new byte[] {1, 2, 3})).isNull();
        assertThat(MediaType.detectMediaType(ascii("ID3\u0004"))).isEqualTo("audio/mpeg");
        assertThat(MediaType.detectMediaType(new byte[] {(byte) 0xff, (byte) 0xfb, (byte) 0x90, 0x64})).isEqualTo("audio/mpeg");
        assertThat(MediaType.detectMediaType(new byte[] {(byte) 0xff, (byte) 0xf3, (byte) 0x90, 0x64})).isEqualTo("audio/mpeg");
        assertThat(MediaType.detectMediaType(new byte[] {(byte) 0xff, (byte) 0xf1, (byte) 0x50, (byte) 0x80})).isEqualTo("audio/aac");
        assertThat(MediaType.detectMediaType(ascii("RIFF\0\0\0\0WAVEfmt "))).isEqualTo("audio/wav");
        assertThat(MediaType.detectMediaType(ascii("OggS\0\u0002"))).isEqualTo("audio/ogg");
        assertThat(MediaType.detectMediaType(ascii("fLaC\0\0\0\""))).isEqualTo("audio/flac");
        assertThat(MediaType.detectMediaType(ascii("FORM\0\0\0\0AIFFCOMM"))).isEqualTo("audio/aiff");
        assertThat(MediaType.detectMediaType(ascii("RIFF\0\0\0\0AVI LIST"))).isEqualTo("video/x-msvideo");
        assertThat(MediaType.detectMediaType(hex("1a45dfa39f4286810142f7810142f2810442f381084282847765626d"))).isEqualTo("video/webm");
        assertThat(MediaType.detectMediaType(hex("1a45dfa3a34286810142f7810142f2810442f381084282886d6174726f736b61")))
                .isEqualTo("video/x-matroska");
        assertThat(MediaType.detectMediaType(ascii("OggS\0\u0002" + "\0".repeat(20) + "\u0001*\u0080theora")))
                .isEqualTo("video/ogg");
        assertThat(MediaType.detectMediaType(new byte[] {(byte) 0xff, (byte) 0xfe, 0x61, 0x00})).isNull();
        assertThat(Media.bytes(PNG, null, null).mediaType()).isEqualTo("image/png");
        assertThat(Media.bytes(new byte[] {1, 2, 3}, null, null).mediaType()).isEqualTo("application/octet-stream");
        assertThat(Media.bytes(new byte[] {1, 2, 3}, "image/x-custom", null).mediaType()).isEqualTo("image/x-custom");
    }

    @Test
    @DisplayName("tells ISO-BMFF brands apart")
    void tellsIsoBmffBrandsApart() {
        assertThat(MediaType.detectMediaType(hex("000000206674797061766966000000004d695072617669666d6961666d696631")))
                .isEqualTo("image/avif");
        assertThat(MediaType.detectMediaType(hex("000000186674797061766973000000006d73663161766973"))).isEqualTo("image/avif");
        assertThat(MediaType.detectMediaType(hex("000000246674797068656963000000006d6966314d6950726d6961664d694842")))
                .isEqualTo("image/heic");
        assertThat(MediaType.detectMediaType(hex("00000018667479706d69663100000000617669666d69663100000000")))
                .isEqualTo("image/avif");
        assertThat(MediaType.detectMediaType(hex("00000018667479706d69663100000000686569636d69663100000000")))
                .isEqualTo("image/heic");
        assertThat(MediaType.detectMediaType(hex("000000206674797069736f6d0000020069736f6d69736f32617663316d703431")))
                .isEqualTo("video/mp4");
        assertThat(MediaType.detectMediaType(hex("00000014667479707174202000000200717420200000000877696465")))
                .isEqualTo("video/quicktime");
        assertThat(MediaType.detectMediaType(hex("0000001c667479704d344120000002004d34412069736f6d69736f3200000008")))
                .isEqualTo("audio/mp4");
        assertThat(Media.bytes(hex("000000206674797061766966000000004d695072617669666d6961666d696631"), null, null).kind())
                .isEqualTo(Media.Kind.IMAGE);
    }

    @Test
    @DisplayName("materializes url assets through the request executor once")
    @Disabled("needs: packages/ai/src/route/executor.ts (RequestExecutor, dynamicResponse harness)")
    void materializesUrlAssets() {}

    @Test
    @DisplayName("caches decoded base64 bytes and encodes owned bytes lazily")
    void cachesDecodedBase64Bytes() {
        Asset fromBase64 = Media.base64("AQID", "image/png", null);
        byte[] decoded = T.run(fromBase64.bytes());
        assertThat(decoded).isEqualTo(new byte[] {1, 2, 3});
        assertThat(T.run(fromBase64.bytes())).isSameAs(decoded);
        assertThat(T.run(fromBase64.base64())).isEqualTo("AQID");

        Asset fromBytes = Media.bytes(new byte[] {1, 2, 3}, "image/png", null);
        String encoded = T.run(fromBytes.base64());
        assertThat(encoded).isEqualTo("AQID");
        assertThat(T.run(fromBytes.base64())).isEqualTo(encoded);
        assertThat(T.run(fromBytes.dataUrl())).isEqualTo("data:image/png;base64,AQID");

        assertThat(tagOf(failure(Media.base64("not base64!", "image/png", null).bytes()))).isEqualTo("InvalidRequest");
        assertThat(tagOf(failure(Media.ref("openai", "file_1", null, null).bytes()))).isEqualTo("InvalidRequest");
    }

    @Test
    @DisplayName("serializes assets inside messages and restores them as Media.Asset")
    @Disabled("needs: packages/ai/src/schema/messages.ts (Message codec) and Media.AssetSchema Schema codec")
    void serializesAssetsInsideMessages() {}

    @Test
    @DisplayName("keeps transient url download headers out of toJSON and AssetSchema encoding")
    @Disabled("needs: Media.AssetSchema Schema codec (Schema.decodeTo) which is not ported")
    void keepsTransientHeadersOutOfJson() {}

    @Test
    @DisplayName("fails url downloads with non-2xx status as a typed AIError keeping http and body")
    @Disabled("needs: packages/ai/src/route/executor.ts (HTTP download and http status on the reason)")
    void failsUrlDownloadsWithNon2xx() {}

    @Test
    @DisplayName("reads files with sniffed media types and writes materialized assets")
    void readsFilesWithSniffedTypes() throws IOException {
        Path dir = Files.createTempDirectory("media-test");
        Path source = dir.resolve("source.bin");
        Files.write(source, PNG);

        Asset asset = T.run(Media.file(source.toString(), null));
        assertThat(asset.mediaType()).isEqualTo("image/png");
        assertThat(asset.source()).isEqualTo(new Media.BytesSource(PNG, "image/png"));

        Path plain = dir.resolve("notes.md");
        Files.write(plain, "# hi".getBytes(StandardCharsets.UTF_8));
        assertThat(T.run(Media.file(plain.toString(), null)).mediaType()).isEqualTo("text/markdown");

        for (String[] entry : List.of(
                new String[] {"photo.avif", "image/avif"},
                new String[] {"photo.HEIC", "image/heic"},
                new String[] {"photo.heif", "image/heif"},
                new String[] {"clip.mov", "video/quicktime"})) {
            Files.write(dir.resolve(entry[0]), new byte[] {1, 2, 3});
            assertThat(T.run(Media.file(dir.resolve(entry[0]).toString(), null)).mediaType()).isEqualTo(entry[1]);
        }

        Path target = dir.resolve("copy.png");
        T.run(Media.write(Media.base64("AQID", "image/png", null), target.toString()));
        assertThat(Files.readAllBytes(target)).isEqualTo(new byte[] {1, 2, 3});

        assertThat(tagOf(failure(Media.file(dir.resolve("missing.png").toString(), null)))).isEqualTo("InvalidRequest");
    }

    @Test
    @DisplayName("streams a URL download into place and leaves an existing file alone when the download fails")
    @Disabled("needs: packages/ai/src/route/executor.ts (streamed download and dynamicResponse harness)")
    void streamsUrlDownloadIntoPlace() {}
}
