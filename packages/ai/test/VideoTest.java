package opencode.ai;

// Port of ai/test/video.test.ts. Case-for-case titles; bodies still need translating (see port/status/m10-ai-05.md).

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

class VideoTest {
    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("maps the request onto xAI's body and returns the job without polling")
    void case001() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("leaves aspect out for auto when a start image sets the shape, and sends it otherwise")
    void case002() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("sends a native source video to edits or extensions through native.mode")
    void case003() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("rejects reference videos, which xAI has no field for, before sending")
    void case004() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("rejects start and end frames that are known not to be images before sending")
    void case005() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("Media.image throws a typed AIError for a known non-image")
    void case006() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("sends frames whose type it can't tell, like URLs and provider file references")
    void case007() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("rejects durations that aren't positive seconds before sending")
    void case008() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("never retries a failed submit")
    void case009() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("reads one status per call by job ID")
    void case010() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("encodes the job ID into the request path")
    void case011() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("returns the finished video as an expiring URL with xAI metadata")
    void case012() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("fails a result read before the job finishes")
    void case013() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("fails the result of ${terminal.body.error?.code ?? terminal.body.status} jobs with the provider body")
    void case014() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("returns moderated results and fails withheld videos as a content policy failure")
    void case015() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("fails cancel as unsupported without sending a request, since xAI has no cancel endpoint")
    void case016() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("generate submits, polls the job until it finishes, then reads the result")
    void case017() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("stream emits progress, then each video and finish")
    void case018() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("generate fails with a Timeout reason when the job outlives poll.timeout")
    void case019() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("retries a 503 status read and a 503 result read")
    void case020() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("waits for a 429 retry-after before reading the status again")
    void case021() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("fails a 400 status read without retrying")
    void case022() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("streams a URL asset's bytes from the network with its download headers")
    void case023() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

    @Test
    @Disabled("needs: opencode/packages/ai/src/providers/xai.ts, test/lib/http.ts")
    @DisplayName("streams inline bytes without a request")
    void case024() {
        // Body not translated yet: depends on unported providers/HTTP harness.
    }

}
