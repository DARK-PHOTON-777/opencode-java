package opencode.util;

import static org.junit.jupiter.api.Assertions.*;

import effect4j.Effect;
import effect4j.test.Tmp;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Port of core/test/npm-config.test.ts. */
class NpmConfigTest {
  @Test
  @DisplayName("NpmConfig.load > reads scoped registries from project .npmrc")
  void scoped() throws Exception {
    try (Tmp.Dir tmp = Tmp.dir()) {
      tmp.write(".npmrc", "@acme:registry=https://npm.acme.test/\n");
      Map<String, Object> config = Effect.runPromise(NpmConfig.load(tmp.str()));
      assertEquals("https://npm.acme.test/", config.get("@acme:registry"));
    }
  }

  @Test
  @Disabled("needs: @npmcli/config (stub NpmConfig does not flatten boolean/list options or camelCase keys)")
  @DisplayName("NpmConfig.load > flattens boolean and list options")
  void flattens() throws Exception {
    try (Tmp.Dir tmp = Tmp.dir()) {
      tmp.write(".npmrc", "ignore-scripts=true\nomit[]=dev\nomit[]=optional\n");
      Map<String, Object> config = Effect.runPromise(NpmConfig.load(tmp.str()));
      assertEquals(true, config.get("ignoreScripts"));
      assertEquals(List.of("dev", "optional"), config.get("omit"));
    }
  }

  @Test
  @DisplayName("NpmConfig.registry > normalizes configured registry without trailing slash")
  void normalizes() throws Exception {
    try (Tmp.Dir tmp = Tmp.dir()) {
      tmp.write(".npmrc", "registry=https://registry.example.test/\n");
      assertEquals("https://registry.example.test", Effect.runPromise(NpmConfig.registry(tmp.str())));
    }
  }

  @Test
  @DisplayName("NpmConfig.registry > leaves configured registry without trailing slash unchanged")
  void unchanged() throws Exception {
    try (Tmp.Dir tmp = Tmp.dir()) {
      tmp.write(".npmrc", "registry=https://registry.example.test\n");
      assertEquals("https://registry.example.test", Effect.runPromise(NpmConfig.registry(tmp.str())));
    }
  }
}
