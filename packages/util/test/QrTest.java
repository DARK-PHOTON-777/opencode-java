package opencode.util;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.File;
import java.math.BigInteger;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Port of util/test/qr.test.ts. The jsQR decoder has no JVM counterpart, so the "decode" cases check the same
 * property one level lower: the rendered SVG / terminal output reads back to exactly the encoder's modules
 * (the encoder itself is checked against the uqr reference fixtures).
 */
class QrTest {
  record Fixture(int version, String text, boolean[][] modules) {}

  static final List<Fixture> golden = load();

  static List<Fixture> load() {
    try {
      JsonNode root = new ObjectMapper().readTree(new File("opencode/packages/util/test/fixtures/qr.json"));
      List<Fixture> out = new ArrayList<>();
      for (JsonNode f : root) {
        List<boolean[]> rows = new ArrayList<>();
        for (JsonNode r : f.get("rows")) {
          String bits = new BigInteger(r.asText(), 16).toString(2).substring(1);
          boolean[] row = new boolean[bits.length()];
          for (int i = 0; i < row.length; i++) row[i] = bits.charAt(i) == '1';
          rows.add(row);
        }
        out.add(new Fixture(f.get("version").asInt(), f.get("text").asText(), rows.toArray(new boolean[0][])));
      }
      return out;
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  static Stream<Arguments> all() {
    return golden.stream().map(f -> Arguments.of(f.version(), f.text().substring(0, Math.min(40, f.text().length())), f));
  }

  static Stream<Arguments> decodable() {
    return golden.stream().filter(f -> f.version() != 23).map(f -> Arguments.of(f.version(), f));
  }

  @ParameterizedTest(name = "matches the reference encoder at version {0}: {1}")
  @MethodSource("all")
  @DisplayName("matches the reference encoder at version %i: %s")
  void matchesReference(int version, String ignored, Fixture fixture) {
    boolean[][] modules = Qr.encode(fixture.text());
    assertEquals(version * 4 + 17, modules.length);
    assertArrayEquals(fixture.modules(), modules);
  }

  @ParameterizedTest(name = "SVG and terminal output decode at version {0}")
  @MethodSource("decodable")
  @DisplayName("SVG and terminal output decode at version %i")
  void svgAndTerminalDecode(int version, Fixture fixture) {
    assertArrayEquals(
        withBorder(fixture.modules(), 4),
        fromSVG(Qr.renderSVG(fixture.text(), new Qr.SvgOptions(4, null, null))));
    assertArrayEquals(
        withBorder(fixture.modules(), 1),
        fromUnicode(Qr.renderUnicodeCompact(fixture.text(), new Qr.UnicodeOptions(1))));
  }

  @Test
  @DisplayName("random pairing payloads decode")
  void randomPairing() {
    SecureRandom random = new SecureRandom();
    for (int i = 0; i < 30; i++) {
      byte[] code = new byte[16];
      random.nextBytes(code);
      StringBuilder urls = new StringBuilder();
      int n = 1 + (i % 5);
      for (int j = 0; j < n; j++) urls.append(j > 0 ? "," : "").append("\"http://192.168." + i + "." + (j + 1) + ":4096\"");
      String text = "{\"code\":\"" + Base64.getUrlEncoder().withoutPadding().encodeToString(code) + "\",\"urls\":[" + urls + "]}";
      int border = (i % 3) + 1;
      boolean[][] expected = withBorder(Qr.encode(text), border);
      assertArrayEquals(expected, fromUnicode(Qr.renderUnicodeCompact(text, new Qr.UnicodeOptions(border))));
    }
  }

  @Test
  @DisplayName("renders the SVG as uqr did")
  void rendersSvg() {
    String svg = Qr.renderSVG("hello", new Qr.SvgOptions(4, "currentColor", "transparent"));
    assertTrue(svg.startsWith(
        "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 290 290\"><rect fill=\"transparent\" width=\"290\" height=\"290\"/><path fill=\"currentColor\" d=\"M40,40h10v10h-10zM50,40h10v10h-10z"));
    assertArrayEquals(withBorder(golden.get(0).modules(), 4), fromSVG(svg));
  }

  @Test
  @DisplayName("renders terminal rows in pairs and shows the background below the last odd row")
  void terminalRows() {
    String[] lines = Qr.renderUnicodeCompact("hello", new Qr.UnicodeOptions(2)).split("\n", -1);
    assertEquals(13, lines.length);
    for (String line : lines) assertEquals(25, line.codePointCount(0, line.length()));
    assertEquals("█".repeat(25), lines[0]);
    assertEquals("▀".repeat(25), lines[lines.length - 1]);
    assertArrayEquals(withBorder(golden.get(0).modules(), 2), fromUnicode(String.join("\n", lines)));
  }

  @Test
  @DisplayName("rejects text longer than version 40 holds")
  void rejectsTooLong() {
    assertEquals(177, Qr.encode("a".repeat(2953)).length);
    // upstream throws RangeError; the JVM port throws IllegalArgumentException
    assertThrows(IllegalArgumentException.class, () -> Qr.encode("a".repeat(2954)));
  }

  static boolean[][] withBorder(boolean[][] modules, int border) {
    int width = modules.length + border * 2;
    boolean[][] out = new boolean[width][width];
    for (int y = 0; y < modules.length; y++) for (int x = 0; x < modules[y].length; x++) out[y + border][x + border] = modules[y][x];
    return out;
  }

  static boolean[][] fromSVG(String svg) {
    Matcher vb = Pattern.compile("viewBox=\"0 0 (\\d+)").matcher(svg);
    assertTrue(vb.find());
    int width = Integer.parseInt(vb.group(1)) / 10;
    boolean[][] modules = new boolean[width][width];
    Matcher m = Pattern.compile("M(\\d+),(\\d+)h10v10h-10z").matcher(svg);
    while (m.find()) modules[Integer.parseInt(m.group(2)) / 10][Integer.parseInt(m.group(1)) / 10] = true;
    return modules;
  }

  // Reverses the half-block encoding and drops the padding row under the last line.
  static boolean[][] fromUnicode(String text) {
    String[] lines = text.split("\n", -1);
    List<boolean[]> rows = new ArrayList<>();
    for (String line : lines) {
      int[] chars = line.codePoints().toArray();
      boolean[] top = new boolean[chars.length];
      boolean[] bottom = new boolean[chars.length];
      for (int i = 0; i < chars.length; i++) {
        switch (chars[i]) {
          case 0x2588 -> {}
          case 0x2580 -> bottom[i] = true;
          case 0x2584 -> top[i] = true;
          case ' ' -> {
            top[i] = true;
            bottom[i] = true;
          }
          default -> fail("unexpected char " + chars[i]);
        }
      }
      rows.add(top);
      rows.add(bottom);
    }
    int keep = lines[0].codePointCount(0, lines[0].length());
    return rows.subList(0, keep).toArray(new boolean[0][]);
  }
}
