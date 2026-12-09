package effect4j.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import effect4j.Effect;
import effect4j.provider.ChatTypes.Message;
import effect4j.provider.ChatTypes.Request;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Hits a real Ollama server; skipped unless OLLAMA_BASE_URL and OLLAMA_MODEL are set. */
class LiveOllamaTest {

    @Test
    void sayHiAgainstRealOllama() {
        String baseUrl = System.getenv("OLLAMA_BASE_URL");
        String model = System.getenv("OLLAMA_MODEL");
        assumeTrue(baseUrl != null && !baseUrl.isBlank(), "OLLAMA_BASE_URL not set");
        assumeTrue(model != null && !model.isBlank(), "OLLAMA_MODEL not set");

        var client = new OpenAiChatClient(baseUrl, null);
        var req = new Request(model, List.of(Message.user("Say hi")), List.of(), null, null);

        var result = Effect.runSync(client.complete(req));

        assertThat(result.text()).isNotBlank();
    }
}
