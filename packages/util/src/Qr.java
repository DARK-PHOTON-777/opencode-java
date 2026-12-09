package opencode.util;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Port of util/src/qr.ts. QR Code encoder (ISO/IEC 18004) for byte-mode text at error correction level L,
 * following the structure of Project Nayuki's QR Code generator (MIT).
 */
public final class Qr {
  private Qr() {}

  // Error correction codewords per block and block count at level L, for versions 1 to 40.
  private static final int[] ECC_PER_BLOCK = {
    7, 10, 15, 20, 26, 18, 20, 24, 30, 18, 20, 24, 26, 30, 22, 24, 28, 30, 28, 28, 28, 28, 30, 30, 26, 28, 30, 30, 30, 30,
    30, 30, 30, 30, 30, 30, 30, 30, 30, 30
  };
  private static final int[] BLOCKS = {
    1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6, 6, 6, 6, 7, 8, 8, 9, 9, 10, 12, 12, 12, 13, 14, 15, 16, 17, 18, 19, 19,
    20, 21, 22, 24, 25
  };

  @FunctionalInterface
  private interface Mask {
    boolean test(int x, int y);
  }

  private static final Mask[] MASKS = {
    (x, y) -> (x + y) % 2 == 0,
    (x, y) -> y % 2 == 0,
    (x, y) -> x % 3 == 0,
    (x, y) -> (x + y) % 3 == 0,
    (x, y) -> (Math.floorDiv(x, 3) + Math.floorDiv(y, 2)) % 2 == 0,
    (x, y) -> ((x * y) % 2) + ((x * y) % 3) == 0,
    (x, y) -> (((x * y) % 2) + ((x * y) % 3)) % 2 == 0,
    (x, y) -> (((x + y) % 2) + ((x * y) % 3)) % 2 == 0,
  };

  @FunctionalInterface
  private interface Draw {
    void set(int x, int y, boolean dark);
  }

  /** Options for {@link #renderSVG}; null fields use the defaults (border 1, "black", "white"). */
  public record SvgOptions(Integer border, String blackColor, String whiteColor) {
    public static SvgOptions none() {
      return new SvgOptions(null, null, null);
    }
  }

  /** Options for {@link #renderUnicodeCompact}; a null border means 1. */
  public record UnicodeOptions(Integer border) {
    public static UnicodeOptions none() {
      return new UnicodeOptions(null);
    }
  }

  /** Encodes text as UTF-8 into the smallest QR Code that fits. Rows of modules without a quiet zone; true is dark. */
  public static boolean[][] encode(String text) {
    byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
    int version = 0;
    for (int v = 1; v <= 40; v++) {
      if (4 + (v < 10 ? 8 : 16) + bytes.length * 8 <= dataCapacity(v) * 8) {
        version = v;
        break;
      }
    }
    if (version == 0) throw new IllegalArgumentException("Text is too long for a QR Code: " + bytes.length + " bytes");

    int size = version * 4 + 17;
    boolean[][] modules = new boolean[size][size];
    boolean[][] reserved = new boolean[size][size];
    drawFunctionPatterns(version, size, (x, y, dark) -> {
      modules[y][x] = dark;
      reserved[y][x] = true;
    });
    drawCodewords(modules, reserved, addErrorCorrection(dataCodewords(bytes, version), version));

    boolean[][][] candidates = new boolean[MASKS.length][][];
    int[] scores = new int[MASKS.length];
    for (int index = 0; index < MASKS.length; index++) {
      boolean[][] masked = new boolean[size][size];
      for (int y = 0; y < size; y++)
        for (int x = 0; x < size; x++)
          masked[y][x] = modules[y][x] != (!reserved[y][x] && MASKS[index].test(x, y));
      drawFormat(index, size, (x, y, dark) -> masked[y][x] = dark);
      candidates[index] = masked;
      scores[index] = penalty(masked);
    }
    int best = 0;
    for (int i = 1; i < scores.length; i++) if (scores[i] < scores[best]) best = i;
    return candidates[best];
  }

  public static String renderSVG(String text) {
    return renderSVG(text, SvgOptions.none());
  }

  /** Renders text as an SVG QR Code with 10-unit modules and a quiet zone of {@code border} modules. */
  public static String renderSVG(String text, SvgOptions options) {
    boolean[][] modules = addBorder(encode(text), options.border() != null ? options.border() : 1);
    int width = modules.length * 10;
    StringBuilder path = new StringBuilder();
    for (int y = 0; y < modules.length; y++)
      for (int x = 0; x < modules[y].length; x++)
        if (modules[y][x]) path.append("M").append(x * 10).append(",").append(y * 10).append("h10v10h-10z");
    return "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 " + width + " " + width + "\">"
        + "<rect fill=\"" + escapeAttribute(options.whiteColor() != null ? options.whiteColor() : "white")
        + "\" width=\"" + width + "\" height=\"" + width + "\"/>"
        + "<path fill=\"" + escapeAttribute(options.blackColor() != null ? options.blackColor() : "black")
        + "\" d=\"" + path + "\"/></svg>";
  }

  public static String renderUnicodeCompact(String text) {
    return renderUnicodeCompact(text, UnicodeOptions.none());
  }

  /**
   * Renders text as a QR Code for a terminal, two modules per character with half blocks. Light modules draw as
   * blocks and dark modules as the terminal background, rows are joined with "\n", and the quiet zone is
   * {@code border} modules.
   */
  public static String renderUnicodeCompact(String text, UnicodeOptions options) {
    boolean[][] modules = addBorder(encode(text), options.border() != null ? options.border() : 1);
    List<String> lines = new ArrayList<>();
    for (int line = 0; line < (modules.length + 1) / 2; line++) {
      StringBuilder sb = new StringBuilder();
      for (int x = 0; x < modules[line * 2].length; x++) {
        boolean top = modules[line * 2][x];
        // The symbol has an odd number of rows, so the last line's missing bottom half shows the terminal background.
        boolean bottom = line * 2 + 1 < modules.length ? modules[line * 2 + 1][x] : true;
        if (top) sb.append(bottom ? " " : "▄");
        else sb.append(bottom ? "▀" : "█");
      }
      lines.add(sb.toString());
    }
    return String.join("\n", lines);
  }

  private static void drawFunctionPatterns(int version, int size, Draw set) {
    for (int i = 0; i < size; i++) {
      set.set(6, i, i % 2 == 0);
      set.set(i, 6, i % 2 == 0);
    }
    int[][] finders = {{3, 3}, {size - 4, 3}, {3, size - 4}};
    for (int[] c : finders)
      for (int dy = -4; dy <= 4; dy++)
        for (int dx = -4; dx <= 4; dx++) {
          int x = c[0] + dx;
          int y = c[1] + dy;
          int distance = Math.max(Math.abs(dx), Math.abs(dy));
          if (x >= 0 && x < size && y >= 0 && y < size) set.set(x, y, distance != 2 && distance != 4);
        }

    int[] positions = alignmentPositions(version, size);
    int last = positions.length - 1;
    for (int i = 0; i < positions.length; i++)
      for (int j = 0; j < positions.length; j++) {
        // Skip the three corners that hold finder patterns.
        if ((i == 0 && j == 0) || (i == 0 && j == last) || (i == last && j == 0)) continue;
        int cx = positions[i];
        int cy = positions[j];
        for (int dy = -2; dy <= 2; dy++)
          for (int dx = -2; dx <= 2; dx++) set.set(cx + dx, cy + dy, Math.max(Math.abs(dx), Math.abs(dy)) != 1);
      }

    // Reserves the format areas; the real format bits are drawn once the mask is chosen.
    drawFormat(0, size, set);
    if (version < 7) return;
    int bits = bch(version, 12, 0x1f25);
    for (int i = 0; i < 18; i++) {
      int a = size - 11 + (i % 3);
      int b = i / 3;
      boolean dark = ((bits >>> i) & 1) == 1;
      set.set(a, b, dark);
      set.set(b, a, dark);
    }
  }

  private static int[] alignmentPositions(int version, int size) {
    if (version == 1) return new int[0];
    int count = version / 7 + 2;
    int step = version == 32 ? 26 : (int) Math.ceil((version * 4 + 4) / (double) (count * 2 - 2)) * 2;
    int[] out = new int[count];
    out[0] = 6;
    for (int i = 0; i < count - 1; i++) out[i + 1] = size - 7 - (count - 2 - i) * step;
    return out;
  }

  private static void drawFormat(int mask, int size, Draw set) {
    // Level L is 0b01 in the format information.
    int bits = bch((1 << 3) | mask, 10, 0x537) ^ 0x5412;
    for (int i = 0; i <= 5; i++) set.set(8, i, bit(bits, i));
    set.set(8, 7, bit(bits, 6));
    set.set(8, 8, bit(bits, 7));
    set.set(7, 8, bit(bits, 8));
    for (int i = 9; i < 15; i++) set.set(14 - i, 8, bit(bits, i));
    for (int i = 0; i < 8; i++) set.set(size - 1 - i, 8, bit(bits, i));
    for (int i = 8; i < 15; i++) set.set(8, size - 15 + i, bit(bits, i));
    set.set(8, size - 8, true);
  }

  private static boolean bit(int bits, int i) {
    return ((bits >>> i) & 1) == 1;
  }

  // Appends the BCH remainder of `data` for a generator polynomial of the given degree.
  private static int bch(int data, int degree, int generator) {
    int remainder = data;
    for (int i = 0; i < degree; i++) remainder = (remainder << 1) ^ ((remainder >>> (degree - 1)) * generator);
    return (data << degree) | remainder;
  }

  private static int[] dataCodewords(byte[] bytes, int version) {
    int capacity = dataCapacity(version);
    List<Integer> bits = new ArrayList<>();
    append(bits, 0b0100, 4);
    append(bits, bytes.length, version < 10 ? 8 : 16);
    for (byte b : bytes) append(bits, b & 0xff, 8);
    append(bits, 0, Math.min(4, capacity * 8 - bits.size()));
    append(bits, 0, (8 - (bits.size() % 8)) % 8);
    int[] out = new int[capacity];
    int n = bits.size() / 8;
    for (int i = 0; i < n; i++) {
      int b = 0;
      for (int k = 0; k < 8; k++) b = (b << 1) | bits.get(i * 8 + k);
      out[i] = b;
    }
    for (int i = n; i < capacity; i++) out[i] = (i - n) % 2 == 0 ? 0xec : 0x11;
    return out;
  }

  private static void append(List<Integer> bits, int value, int length) {
    for (int i = length - 1; i >= 0; i--) bits.add((value >>> i) & 1);
  }

  private static int[] addErrorCorrection(int[] data, int version) {
    int blocks = BLOCKS[version - 1];
    int ecc = ECC_PER_BLOCK[version - 1];
    int raw = rawModules(version) / 8;
    // The first `short` blocks hold one data codeword fewer than the rest.
    int shortCount = blocks - (raw % blocks);
    int shortLength = raw / blocks - ecc;
    int[] divisor = reedSolomonDivisor(ecc);
    int[][] split = new int[blocks][];
    for (int i = 0; i < blocks; i++) {
      int start = i * shortLength + Math.max(0, i - shortCount);
      int end = Math.min(data.length, start + shortLength + (i < shortCount ? 0 : 1));
      split[i] = java.util.Arrays.copyOfRange(data, Math.min(start, data.length), end);
    }
    int[][] rem = new int[blocks][];
    for (int i = 0; i < blocks; i++) rem[i] = reedSolomonRemainder(split[i], divisor);
    List<Integer> out = new ArrayList<>();
    interleave(out, split, shortLength + 1);
    interleave(out, rem, ecc);
    return out.stream().mapToInt(Integer::intValue).toArray();
  }

  private static void interleave(List<Integer> out, int[][] rows, int length) {
    for (int i = 0; i < length; i++) for (int[] row : rows) if (i < row.length) out.add(row[i]);
  }

  private static void drawCodewords(boolean[][] modules, boolean[][] reserved, int[] codewords) {
    int size = modules.length;
    int i = 0;
    for (int right = size - 1; right >= 1; right -= 2) {
      // The vertical timing pattern takes column 6, so the column pair shifts left past it.
      if (right == 6) right = 5;
      for (int vertical = 0; vertical < size; vertical++)
        for (int j = 0; j < 2; j++) {
          int x = right - j;
          int y = ((right + 1) & 2) == 0 ? size - 1 - vertical : vertical;
          if (reserved[y][x] || i >= codewords.length * 8) continue;
          modules[y][x] = ((codewords[i >>> 3] >>> (7 - (i & 7))) & 1) == 1;
          i++;
        }
    }
  }

  private static int penalty(boolean[][] modules) {
    int size = modules.length;
    int lines = 0;
    for (int y = 0; y < size; y++) lines += linePenalty(modules[y]);
    for (int x = 0; x < size; x++) {
      boolean[] column = new boolean[size];
      for (int y = 0; y < size; y++) column[y] = modules[y][x];
      lines += linePenalty(column);
    }
    // Each 2x2 block of one colour, found from its bottom-right module.
    int boxes = 0;
    for (int y = 1; y < size; y++)
      for (int x = 1; x < size; x++) {
        boolean dark = modules[y][x];
        if (dark == modules[y][x - 1] && dark == modules[y - 1][x - 1] && dark == modules[y - 1][x]) boxes++;
      }
    int dark = 0;
    for (boolean[] row : modules) for (boolean m : row) if (m) dark++;
    int total = size * size;
    return lines + boxes * 3 + ((int) Math.ceil(Math.abs(dark * 20 - total * 10) / (double) total) - 1) * 10;
  }

  // Scores runs of five or more same-coloured modules, and 1:1:3:1:1 finder-like patterns with 4 light modules on a side.
  private static int linePenalty(boolean[] line) {
    int size = line.length;
    int[] history = new int[7];
    int result = 0;
    boolean color = false;
    int run = 0;
    for (boolean dark : line) {
      if (dark == color) {
        run++;
        if (run == 5) result += 3;
        if (run > 5) result++;
        continue;
      }
      push(history, run, size);
      if (!color) result += finders(history) * 40;
      color = dark;
      run = 1;
    }
    if (color) {
      push(history, run, size);
      run = 0;
    }
    push(history, run + size, size);
    return result + finders(history) * 40;
  }

  private static void push(int[] history, int length, int size) {
    int value = history[0] == 0 ? length + size : length;
    System.arraycopy(history, 0, history, 1, 6);
    history[0] = value;
  }

  private static int finders(int[] history) {
    int n = history[1];
    boolean core = n > 0 && history[2] == n && history[3] == n * 3 && history[4] == n && history[5] == n;
    return (core && history[0] >= n * 4 && history[6] >= n ? 1 : 0) + (core && history[6] >= n * 4 && history[0] >= n ? 1 : 0);
  }

  private static int[] reedSolomonDivisor(int degree) {
    int[] result = new int[degree];
    result[degree - 1] = 1;
    int root = 1;
    for (int i = 0; i < degree; i++) {
      for (int j = 0; j < degree; j++) {
        result[j] = multiply(result[j], root);
        if (j + 1 < degree) result[j] ^= result[j + 1];
      }
      root = multiply(root, 2);
    }
    return result;
  }

  private static int[] reedSolomonRemainder(int[] data, int[] divisor) {
    int[] remainder = new int[divisor.length];
    for (int b : data) {
      int factor = b ^ remainder[0];
      int[] next = new int[remainder.length];
      for (int i = 0; i < next.length; i++)
        next[i] = (i + 1 < remainder.length ? remainder[i + 1] : 0) ^ multiply(divisor[i], factor);
      remainder = next;
    }
    return remainder;
  }

  // Multiplies in GF(2^8) modulo x^8 + x^4 + x^3 + x^2 + 1.
  private static int multiply(int x, int y) {
    int z = 0;
    for (int i = 7; i >= 0; i--) {
      z = (z << 1) ^ ((z >>> 7) * 0x11d);
      z ^= ((y >>> i) & 1) * x;
    }
    return z;
  }

  private static int rawModules(int version) {
    int base = (16 * version + 128) * version + 64;
    if (version < 2) return base;
    int count = version / 7 + 2;
    return base - ((25 * count - 10) * count - 55) - (version >= 7 ? 36 : 0);
  }

  private static int dataCapacity(int version) {
    return rawModules(version) / 8 - ECC_PER_BLOCK[version - 1] * BLOCKS[version - 1];
  }

  private static boolean[][] addBorder(boolean[][] modules, int border) {
    int width = modules.length + border * 2;
    boolean[][] out = new boolean[width][width];
    for (int y = 0; y < modules.length; y++) System.arraycopy(modules[y], 0, out[y + border], border, modules[y].length);
    return out;
  }

  private static String escapeAttribute(String value) {
    return value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
  }
}
