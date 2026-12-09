package opencode.ai.protocols;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Port of test/provider/open-responses-replay.test.ts (9 expanded cases; 3 source-level). Protocol ids in titles are placeholders until the route harness lands. */
class OpenResponsesReplayTest {
    @Nested
    @DisplayName("message replay (per protocol: open-responses and openai-responses)")
    class MessageReplay {
        @Test
        @DisplayName("marks assistant text completed regardless of stored status")
        @Disabled("needs: ai/src/api-internal.ts, ai/src/route/client.ts, ai/src/providers/openai.ts")
        void marksAssistantTextCompletedOpenAI() {
            throw new UnsupportedOperationException("needs: ai/src/api-internal.ts, ai/src/route/client.ts, ai/src/providers/openai.ts");
        }

        @Test
        @DisplayName("marks assistant text completed regardless of stored status")
        @Disabled("needs: ai/src/api-internal.ts, ai/src/route/client.ts, ai/src/providers/openai-compatible-responses.ts")
        void marksAssistantTextCompletedCompatible() {
            throw new UnsupportedOperationException("needs: ai/src/api-internal.ts, ai/src/route/client.ts, ai/src/providers/openai-compatible-responses.ts");
        }

        @Test
        @DisplayName("replays truncated text as completed while retaining the response finish reason")
        @Disabled("needs: ai/src/api-internal.ts, ai/src/route/client.ts, ai/src/providers/openai.ts")
        void replaysTruncatedTextOpenAI() {
            throw new UnsupportedOperationException("needs: ai/src/api-internal.ts, ai/src/route/client.ts, ai/src/providers/openai.ts");
        }

        @Test
        @DisplayName("replays truncated text as completed while retaining the response finish reason")
        @Disabled("needs: ai/src/api-internal.ts, ai/src/route/client.ts, ai/src/providers/openai-compatible-responses.ts")
        void replaysTruncatedTextCompatible() {
            throw new UnsupportedOperationException("needs: ai/src/api-internal.ts, ai/src/route/client.ts, ai/src/providers/openai-compatible-responses.ts");
        }

    }

    @Nested
    @DisplayName("Responses replay of commentary after a tool call in the same turn")
    class CommentaryReplay {
        @Test
        @DisplayName("drops the phase for <protocol> muse-ember-1.0 (meta, responses)")
        @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
        void dropsPhaseMeta() {
            throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
        }

        @Test
        @DisplayName("drops the phase for <protocol> muse-ember-1.0 (openai)")
        @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
        void dropsPhaseOpenAI() {
            throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
        }

        @Test
        @DisplayName("drops the phase for <protocol> meta/muse-spark-1.3 (compatible)")
        @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
        void dropsPhaseCompatibleMuse() {
            throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
        }

        @Test
        @DisplayName("keeps the phase for <protocol> gpt-6.1 (openai)")
        @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
        void keepsPhaseOpenAI() {
            throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
        }

        @Test
        @DisplayName("keeps the phase for <protocol> example-model (compatible)")
        @Disabled("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)")
        void keepsPhaseCompatible() {
            throw new UnsupportedOperationException("needs: ai/src/route/client.ts, ai/src/providers/*, ai/src/route/transport/index.ts (route harness)");
        }

    }
}
