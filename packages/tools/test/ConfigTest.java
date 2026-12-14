package opencode.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigTest {
    @TempDir Path tmp;

    private Path w(String rel, String text) throws Exception {
        Path p = tmp.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, text);
        return p;
    }

    private Config load(Path explicit, Map<String, String> env) {
        return Config.load(tmp.resolve("proj"), tmp.resolve("home"), explicit, env);
    }

    @Test
    void defaultsAndComments() throws Exception {
        w("proj/opencode.jsonc", "// c\n{ /* x */ \"provider\": {\"baseUrl\": \"http://h/v1\", \"model\": \"m\",}, }");
        Config c = load(null, Map.of());
        assertThat(c.provider().baseUrl()).isEqualTo("http://h/v1");
        assertThat(c.provider().model()).isEqualTo("m");
        assertThat(c.maxSteps()).isEqualTo(25);
        assertThat(c.skillPaths()).isEmpty();
        assertThat(c.systemPrompt()).isNull();
    }

    @Test
    void precedenceAndDeepMerge() throws Exception {
        w("home/.config/opencode/opencode.json",
                "{\"provider\":{\"baseUrl\":\"http://g\",\"model\":\"g\",\"apiKey\":\"k\"},\"maxSteps\":3,\"systemPrompt\":\"G\"}");
        w("proj/opencode.json", "{\"provider\":{\"model\":\"p\",\"temperature\":0.5},\"skills\":{\"paths\":[\"a\"]}}");
        Path ex = w("x.json", "{\"provider\":{\"maxTokens\":99},\"skills\":{\"paths\":[\"b\"]}}");
        Config c = load(ex, Map.of());
        assertThat(c.provider().baseUrl()).isEqualTo("http://g");
        assertThat(c.provider().apiKey()).isEqualTo("k");
        assertThat(c.provider().model()).isEqualTo("p");
        assertThat(c.provider().temperature()).isEqualTo(0.5);
        assertThat(c.provider().maxTokens()).isEqualTo(99);
        assertThat(c.maxSteps()).isEqualTo(3);
        assertThat(c.systemPrompt()).isEqualTo("G");
        assertThat(c.skillPaths()).containsExactly("b");
    }

    @Test
    void envAndFileSubstitution() throws Exception {
        w("proj/secret.txt", "s3cret\n");
        w("proj/opencode.json",
                "{\"provider\":{\"baseUrl\":\"{env:BASE}\",\"apiKey\":\"{file:secret.txt}\",\"model\":\"{env:NOPE}\"}}");
        Config c = load(null, Map.of("BASE", "http://e/v1"));
        assertThat(c.provider().baseUrl()).isEqualTo("http://e/v1");
        assertThat(c.provider().apiKey()).isEqualTo("s3cret");
        assertThat(c.provider().model()).isEmpty();
    }

    @Test
    void envValueWithQuotesIsEscaped() throws Exception {
        w("proj/opencode.json", "{\"provider\":{\"baseUrl\":\"u\",\"systemPrompt\":\"x\"},\"systemPrompt\":\"{env:P}\"}");
        assertThat(load(null, Map.of("P", "say \"hi\"")).systemPrompt()).isEqualTo("say \"hi\"");
    }

    @Test
    void skillsAsToolsIsOffUnlessTrue() throws Exception {
        w("proj/opencode.json", "{\"provider\":{\"baseUrl\":\"u\"}}");
        assertThat(load(null, Map.of()).skillsAsTools()).isFalse();
        w("proj/opencode.json", "{\"provider\":{\"baseUrl\":\"u\"},\"skills\":{\"asTools\":true}}");
        assertThat(load(null, Map.of()).skillsAsTools()).isTrue();
        w("proj/opencode.json", "{\"provider\":{\"baseUrl\":\"u\"},\"skills\":{\"asTools\":\"true\"}}");
        assertThat(load(null, Map.of()).skillsAsTools()).isFalse();
    }

    @Test
    void missingBaseUrlFails() throws Exception {
        w("proj/opencode.json", "{\"provider\":{\"model\":\"m\"}}");
        assertThatThrownBy(() -> load(null, Map.of())).isInstanceOf(Config.ConfigError.class)
                .hasMessageContaining("provider.baseUrl");
        assertThatThrownBy(() -> load(tmp.resolve("nope.json"), Map.of())).isInstanceOf(Config.ConfigError.class);
    }
}
