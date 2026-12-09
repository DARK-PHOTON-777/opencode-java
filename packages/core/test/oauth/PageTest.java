package opencode.core.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Upstream core/test/oauth-page.test.ts. */
class PageTest {
    @Nested
    @DisplayName("OauthCallbackPage")
    class OauthCallbackPage {
        @Test
        @DisplayName("renders a neutral page when sign-in is cancelled")
        void cancelled() {
            String html = Page.cancelled(new Page.CallbackPageOptions("Poe"));
            assertThat(html).contains("Authorization cancelled");
            assertThat(html).contains("You didn't connect OpenCode to Poe.");
            assertThat(html).contains("data-status=\"cancelled\"");
            assertThat(html).doesNotContain("Authorization failed");
            assertThat(html).doesNotContain("<script>");
        }

        @Test
        @DisplayName("escapes bootstrap options embedded in the inline script")
        void escapes() {
            String html = Page.bootstrap(new Page.BootstrapOptions(
                    "/token</script><script>alert(\"path\")</script>",
                    "xAI</script><script>alert(\"provider\")</script>"));
            assertThat(html.split("</script>", -1).length - 1).isEqualTo(1);
            assertThat(html).contains("xAI\\u003c/script>\\u003cscript>alert(\\\"provider\\\")\\u003c/script>");
            assertThat(html).contains("/token\\u003c/script>\\u003cscript>alert(\\\"path\\\")\\u003c/script>");
        }
    }
}
