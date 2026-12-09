package opencode.ai;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Upstream {@code packages/ai/test/image.test.ts}: 32 test call sites, one {@code @Test} each, titles verbatim.
 * Bodies are not translated yet; each case needs the route and provider stack (Image (image.ts)) and is {@code @Disabled}.
 */
@DisplayName("Image")
class ImageTest {
    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("retains ${model.provider} image response body and decode cause: ${body}")
    void case001() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("generates images through the OpenAI Images API")
    void case002() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("sends only model and prompt by default and sniffs bytes when output_format is missing")
    void case003() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("requests inline bytes by default where hosts would return URLs")
    void case004() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("keeps an http url as a URL asset")
    void case005() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("decodes a data url inline with its media type")
    void case006() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("prefers b64_json when url is null")
    void case007() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("rejects an item with neither b64_json nor url")
    void case008() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("classifies an OpenAI stream moderation error event as a content policy rejection")
    void case009() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("ignores unknown OpenAI image stream events")
    void case010() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("lowers aspect to the nearest OpenAI size")
    void case011() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("computes a free size for gateway-hosted models")
    void case012() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("sends OpenRouter an aspect ratio and resolution tier instead of pixels")
    void case013() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("leaves out a resolution OpenRouter doesn't list")
    void case014() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("sizes Vercel AI Gateway ${modelID} through xAI provider options")
    void case015() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("names Google's half tier 512")
    void case016() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("preserves native snake_case and unknown request options")
    void case017() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("routes OpenAI byte inputs and masks through multipart edits")
    void case018() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("routes OpenAI URL and file inputs through JSON edits")
    void case019() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("sends a plain generation unchanged")
    void case020() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("sends input images as input references on the generations endpoint")
    void case021() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("rejects a mask")
    void case022() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("sends OpenAI edits as JSON to the ChatGPT backend, which rejects multipart")
    void case023() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("routes ordered xAI image inputs through JSON edits")
    void case024() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("uses xAI's singular image field for one input")
    void case025() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("decodes URL images and rejects items with neither data nor a URL")
    void case026() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("lowers ordered Google image inputs into generateContent parts")
    void case027() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("rejects unsupported provider inputs before sending")
    void case028() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("generates images through the Google generateContent API")
    void case029() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("returns the image next to filtered Google candidates")
    void case030() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("reports a Google safety stop as a content policy refusal, with its diagnostics")
    void case031() {}

    @Test
    @Disabled("needs: opencode/packages/ai/src/route (sibling batches); body not yet translated")
    @DisplayName("rejects what a route cannot honor before sending anything")
    void case032() {}

}
