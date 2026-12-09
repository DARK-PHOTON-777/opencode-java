package opencode.core.tool;

import static effect4j.test.Expect.*;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Port of core/test/tool-html-markdown-budget.test.ts. Upstream converts in a child process with a watchdog; here the
 * conversion runs on a daemon thread and the same 3s conversion budget is enforced with a future timeout.
 */
class HtmlMarkdownBudgetTest {
    static final int budget = HtmlMarkdown.MAX_MARKDOWN_BYTES - 64 * 1024;

    static Stream<Arguments> cases() {
        return Stream.of(
                Arguments.of("exhausted budget", budget, "x", "", false),
                Arguments.of("one byte short of an empty fence", budget - 13, "x", "", false),
                Arguments.of("last payload byte fits", budget - 15, "x", "\n\n```\nx\n```", false),
                Arguments.of("only an empty fence fits", budget - 14, "x", "\n\n```\n\n```", false),
                Arguments.of("Unicode payload truncates at a code point", budget - 18, "😀é", "\n\n```\n😀\n```", false),
                Arguments.of("quoted payload fits", budget - 23, "x", "\n\n> ```\n> x\n> ```", true),
                Arguments.of("only an empty quoted fence fits", budget - 22, "x", "\n\n> ```\n> \n> ```", true),
                Arguments.of("one byte short of an empty quoted fence", budget - 21, "x", "", true));
    }

    @ParameterizedTest(name = "finishes bounded code conversion: {0}")
    @MethodSource("cases")
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void finishesBoundedCodeConversion(String name, int count, String payload, String suffix, boolean quoted) throws Exception {
        String code = "<pre>" + payload + "</pre>";
        String html = "<p>" + "x".repeat(count) + "</p>" + (quoted ? "<blockquote>" + code + "</blockquote>" : code);
        expect(html.getBytes(StandardCharsets.UTF_8).length <= HtmlMarkdown.MAX_MARKDOWN_BYTES).toBe(true);
        CompletableFuture<String> conversion = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            try {
                conversion.complete(HtmlMarkdown.convertHTMLToMarkdown(html));
            } catch (Throwable t) {
                conversion.completeExceptionally(t);
            }
        });
        thread.setDaemon(true);
        thread.start();
        String output;
        try {
            output = conversion.get(3, TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            thread.interrupt();
            throw new AssertionError("conversion timeout", e);
        }
        expect(output.getBytes(StandardCharsets.UTF_8).length <= HtmlMarkdown.MAX_MARKDOWN_BYTES).toBe(true);
        expect(output).toBe("x".repeat(Math.min(count, budget - 2)) + suffix);
    }
}
