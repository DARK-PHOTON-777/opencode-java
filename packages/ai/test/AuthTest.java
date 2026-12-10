package opencode.ai.route;

import static org.assertj.core.api.Assertions.assertThat;

import effect4j.Effect;
import effect4j.Exit;
import effect4j.test.T;
import java.util.List;
import java.util.Map;
import opencode.ai.Secret;
import opencode.ai.route.Auth.AuthInput;
import opencode.ai.schema.Errors.AIError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Mirrors test/auth.test.ts (8 cases, describe "Auth"). */
@DisplayName("Auth")
class AuthTest {

    static final AuthInput INPUT = new AuthInput(
            "POST", "https://example.test/v1/chat", "{}", Map.of("x-existing", "yes"));

    static <A, E> A run(Effect<A, E> effect, Map<String, String> env) {
        return T.run(Auth.withEnv(env, effect));
    }

    static AIError failure(Effect<?, ?> effect, Map<String, String> env) {
        Exit<?, ?> exit = T.exit(Auth.withEnv(env, effect));
        assertThat(exit).isInstanceOf(Exit.Failure.class);
        return (AIError) ((Exit.Failure<?, ?>) exit).error();
    }

    @Test
    @DisplayName("a secret prints as <redacted> and only Secret.value reads it")
    void secretPrintsRedacted() {
        var secret = Secret.make("sk-fixture");
        assertThat(List.of(secret.toString(), secret.toJSON())).containsExactly("<redacted>", "<redacted>");
        assertThat(Secret.value(secret)).isEqualTo("sk-fixture");
    }

    @Test
    @DisplayName("renders a config credential as bearer auth")
    void rendersConfigCredentialAsBearer() {
        var headers = run(Auth.config("OPENAI_API_KEY").bearer().apply(INPUT), Map.of("OPENAI_API_KEY", "sk-test"));

        assertThat(headers.get("authorization")).isEqualTo("Bearer sk-test");
        assertThat(headers.get("x-existing")).isEqualTo("yes");
    }

    @Test
    @DisplayName("falls back between credential sources before rendering")
    void fallsBackBetweenCredentialSources() {
        var credential = Auth.config("PRIMARY_KEY").orElse(Auth.optional("fallback-key"));
        var headers = run(Auth.header("x-api-key").apply(credential).apply(INPUT), Map.of());

        assertThat(headers.get("x-api-key")).isEqualTo("fallback-key");
        assertThat(headers.get("x-existing")).isEqualTo("yes");
    }

    @Test
    @DisplayName("composes header auth in sequence")
    void composesHeaderAuthInSequence() {
        var headers = run(
                Auth.header("x-tenant-id", "tenant-1").andThen(Auth.bearer("gateway-token")).apply(INPUT), Map.of());

        assertThat(headers.get("x-tenant-id")).isEqualTo("tenant-1");
        assertThat(headers.get("authorization")).isEqualTo("Bearer gateway-token");
        assertThat(headers.get("x-existing")).isEqualTo("yes");
    }

    @Test
    @DisplayName("renders a direct secret as a custom header")
    void rendersDirectSecretAsCustomHeader() {
        var headers = run(Auth.header("api-key", "direct-key").apply(INPUT), Map.of());

        assertThat(headers.get("api-key")).isEqualTo("direct-key");
        assertThat(headers.get("x-existing")).isEqualTo("yes");
    }

    @Test
    @DisplayName("falls back between full auth values")
    void fallsBackBetweenFullAuthValues() {
        var definition = Auth.config("OPENAI_API_KEY").bearer().orElse(Auth.bearer("supplied"));
        var headers = run(definition.apply(INPUT), Map.of());

        assertThat(headers.get("authorization")).isEqualTo("Bearer supplied");
        assertThat(headers.get("x-existing")).isEqualTo("yes");
    }

    @Test
    @DisplayName("reports a missing config credential as Authentication naming the variable")
    void reportsMissingConfigCredential() {
        var error = failure(Auth.toEffect(Auth.config("OPENAI_API_KEY").bearer()).apply(INPUT), Map.of());

        assertThat(error.reason()).isInstanceOf(effect4j.Tagged.class);
        assertThat(((effect4j.Tagged) error.reason())._tag()).isEqualTo("Authentication");
        assertThat(error.getMessage()).contains("OPENAI_API_KEY is not set");
    }

    @Test
    @DisplayName("can intentionally leave auth untouched")
    void canLeaveAuthUntouched() {
        var headers = run(Auth.none.apply(INPUT), Map.of());

        assertThat(headers.get("authorization")).isNull();
        assertThat(headers.get("x-existing")).isEqualTo("yes");
    }
}
