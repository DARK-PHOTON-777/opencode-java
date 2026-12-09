package opencode.util;

import static opencode.util.Path.*;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.File;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Port of util/src/path.test.ts. */
class PathTest {
  @Nested
  @DisplayName("client paths")
  class ClientPaths {
    @Test
    @DisplayName("reads POSIX and Windows paths with the same rules")
    void sameRules() {
      assertEquals("index.ts", getFilename("/repo/src/index.ts"));
      assertEquals("index.ts", getFilename("C:\\repo\\src\\index.ts\\"));
      assertEquals("/repo/src/", getDirectory("/repo/src/index.ts"));
      assertEquals("C:/repo/src/", getDirectory("C:\\repo\\src\\index.ts"));
    }

    @Test
    @DisplayName("preserves root, UNC, mixed, and single-segment behavior")
    void preserves() {
      assertEquals("file", getFilename("\\\\server\\share\\file"));
      assertEquals("//server/share/", getDirectory("\\\\server\\share\\file"));
      assertEquals("C:/repo/src/", getDirectory("C:\\repo/src\\file"));
      assertEquals("/", getDirectory("file"));
      assertEquals("", getFilename(null));
      assertEquals("", getDirectory(""));
    }

    static Stream<Arguments> filenames() {
      return Stream.of(
          Arguments.of("/repo/src/index.ts///", "index.ts"),
          Arguments.of("C:\\repo\\src\\index.ts", "index.ts"),
          Arguments.of("C:\\repo/src\\file", "file"),
          Arguments.of("C:/repo\\src/file/\\", "file"),
          Arguments.of("/", ""),
          Arguments.of("\\", ""),
          Arguments.of("/\\/\\", ""),
          Arguments.of("C:\\", "C:"),
          Arguments.of("file", "file"),
          Arguments.of("", ""));
    }

    @ParameterizedTest(name = "reads the filename from \"{0}\"")
    @MethodSource("filenames")
    @DisplayName("reads the filename from %j")
    void readsFilename(String path, String filename) {
      assertEquals(filename, getFilename(path));
    }

    @Test
    @DisplayName("keeps filename truncation stable")
    void truncationStable() {
      assertEquals("long-compon….tsx", getFilenameTruncated("/repo/long-component-name.tsx", 16));
      assertEquals("abcd…mnop", truncateMiddle("abcdefghijklmnop", 9));
    }

    @Test
    @DisplayName("truncates in the middle without overflowing small widths")
    void truncatesSmall() {
      assertEquals("", truncateMiddle("abcdefghij", 0));
      assertEquals("…", truncateMiddle("abcdefghij", 1));
      assertEquals("a…", truncateMiddle("abcdefghij", 2));
      assertEquals("a…j", truncateMiddle("abcdefghij", 3));
      assertEquals("ab…j", truncateMiddle("abcdefghij", 4));
      assertEquals("abcd", truncateMiddle("abcd", 4));
      assertEquals("abcd", truncateMiddle("abcd", 10));
      assertEquals("a", truncateMiddle("a", 1));
    }
  }

  @Nested
  @DisplayName("encodeFilePath")
  class EncodeFilePath {
    static Stream<Arguments> rows() {
      return Stream.of(
          r("/home/user/project/README.md", "/home/user/project/README.md"),
          r("/home/user/file#name with spaces.txt", "/home/user/file%23name%20with%20spaces.txt"),
          r("/path/to/file#with?special%chars&more.txt", "/path/to/file%23with%3Fspecial%25chars%26more.txt"),
          r("/path/to/file?name.txt", "/path/to/file%3Fname.txt"),
          r("/path/to/file%name.txt", "/path/to/file%25name.txt"),
          r("/home/user/文档/README.md", "/home/user/%E6%96%87%E6%A1%A3/README.md"),
          r("/", "/"),
          r("", ""),
          r("//path//to///file.txt", "//path//to///file.txt"),
          r("src/components/App.tsx", "src/components/App.tsx"),
          r("src\\components\\App.tsx", "src/components/App.tsx"),
          r("D:\\dev\\projects\\opencode\\README.bs.md", "/D:/dev/projects/opencode/README.bs.md"),
          r("D:\\dev\\projects\\opencode/README.bs.md", "/D:/dev/projects/opencode/README.bs.md"),
          r("C:\\Program Files\\MyApp\\file with spaces.txt", "/C:/Program%20Files/MyApp/file%20with%20spaces.txt"),
          r("D:\\projects\\file#name with ?marks.txt", "/D:/projects/file%23name%20with%20%3Fmarks.txt"),
          r("C:\\", "/C:/"),
          r("c:\\users\\test\\file.txt", "/c:/users/test/file.txt"),
          r("D:", "/D:"),
          r("C:\\Users\\test\\", "/C:/Users/test/"),
          r("C:\\Users\\..\\test\\.\\file.txt", "/C:/Users/../test/./file.txt"),
          r("/D:/path/file.txt", "/D:/path/file.txt"));
    }

    static Arguments r(String a, String b) {
      return Arguments.of(a, b);
    }

    @ParameterizedTest(name = "encodes \"{0}\" as \"{1}\"")
    @MethodSource("rows")
    @DisplayName("encodes %p as %p")
    void encodes(String input, String expected) {
      assertEquals(expected, encodeFilePath(input));
    }

    @Test
    @DisplayName("every encoded path forms a file URL that keeps its query")
    void keepsQuery() {
      rows().forEach(a -> {
        String input = (String) a.get()[0];
        URI url = URI.create("file://" + encodeFilePath(input) + "?start=10");
        assertEquals("file", url.getScheme());
        assertEquals("start=10", url.getRawQuery());
      });
    }
  }

  @Nested
  @DisplayName("comparablePathKey")
  class ComparablePathKey {
    @Test
    @DisplayName("lowercases Windows drive and UNC paths while preserving POSIX case")
    void lowercases() {
      assertEquals("c:/repo/sub", comparablePathKey("C:\\Repo\\Sub\\"));
      assertEquals("c:/repo/sub", comparablePathKey("c:/REPO/sub"));
      assertEquals("//server/share/repo", comparablePathKey("\\\\Server\\Share\\Repo\\"));
      assertEquals("/Users/Example/Repo", comparablePathKey("/Users/Example/Repo/"));
      assertEquals("/", comparablePathKey("/"));
    }
  }

  @Nested
  @DisplayName("machine paths")
  class MachinePaths {
    static final List<JsonNode> accepted = new ArrayList<>();
    static final List<JsonNode> refused = new ArrayList<>();

    static {
      try {
        JsonNode root = new ObjectMapper().readTree(new File("opencode/packages/util/test/fixtures/machine-paths.json"));
        for (JsonNode c : root.get("cases")) (c.has("valid") ? refused : accepted).add(c);
      } catch (Exception e) {
        throw new RuntimeException(e);
      }
    }

    static Stream<JsonNode> acceptedCases() {
      return accepted.stream();
    }

    static Stream<String> refusedTexts() {
      return refused.stream().map(c -> c.get("text").asText());
    }

    @ParameterizedTest(name = "parses {0}")
    @MethodSource("acceptedCases")
    @DisplayName("parses %j")
    void parses(JsonNode item) {
      String text = item.get("text").asText();
      assertEquals(
          Optional.of(new MachinePath(item.get("machine").asText(), item.get("path").asText())), parseMachinePath(text));
      assertTrue(isMachinePath(text));
      URI url = URI.create(machineFileURL("http://h", text).orElseThrow());
      assertEquals("/api/experimental/machine/file/read", url.getPath());
      String query = url.getRawQuery();
      assertTrue(query.startsWith("path="));
      assertEquals(item.get("url").asText(), URLDecoder.decode(query.substring(5), StandardCharsets.UTF_8));
    }

    @ParameterizedTest(name = "rejects {0}")
    @MethodSource("refusedTexts")
    @DisplayName("rejects %j")
    void rejects(String text) {
      assertEquals(Optional.empty(), parseMachinePath(text));
      assertFalse(isMachinePath(text));
      assertEquals(Optional.empty(), machineFileURL("http://h", text));
    }

    @Test
    @DisplayName("builds read and list URLs with forward slashes for Windows paths")
    void buildsUrls() {
      assertEquals(
          Optional.of("http://127.0.0.1:4096/api/experimental/machine/file/read?path=win%3AC%3A%2FUsers%2Frootk%2Fwith+space%2Fa.txt"),
          machineFileURL("http://127.0.0.1:4096/", "win:C:\\Users\\rootk\\with space\\a.txt"));
      assertEquals(
          Optional.of("http://h/base/api/experimental/machine/file/list?path=win%3A%7E%2Ffiles"),
          machineFileURL("http://h/base", "win:~\\files", "list"));
      assertEquals(
          Optional.of("http://h/api/experimental/machine/file/read?path=lnx%3A%2Ftmp%2Fa%5Cb%23c.txt"),
          machineFileURL("http://h", "lnx:/tmp/a\\b#c.txt"));
      assertEquals(Optional.empty(), machineFileURL("http://h", "/tmp/a.txt"));
    }
  }
}
