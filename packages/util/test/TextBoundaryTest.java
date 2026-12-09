package opencode.util;

import static effect4j.test.Expect.*;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Port of util/src/text-boundary.test.ts (describe "TextBoundary"). */
class TextBoundaryTest {
  static boolean isWellFormed(String s) {
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (Character.isHighSurrogate(c)) {
        if (i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) i++;
        else return false;
      } else if (Character.isLowSurrogate(c)) return false;
    }
    return true;
  }

  @ParameterizedTest(name = "every head and tail of {0} keeps whole characters within the limit")
  @ValueSource(strings = {"", "ascii", "ab😀cd", "😀é€�😀"})
  void wholeCharacters(String text) {
    for (int limit = 0; limit <= text.length() + 1; limit++) {
      String head = TextBoundary.head(text, limit);
      String tail = TextBoundary.tail(text, limit);
      expect(text.startsWith(head)).toBe(true);
      expect(text.endsWith(tail)).toBe(true);
      for (String part : new String[] {head, tail}) {
        expect(isWellFormed(part)).toBe(true);
        expect(part.length()).toBeLessThanOrEqual(limit);
        expect(part.length()).toBeGreaterThanOrEqual(Math.min(limit, text.length()) - 1);
      }
    }
  }

  @Test
  @DisplayName("keeps malformed input that is not at the cut")
  void malformed() {
    expect(TextBoundary.head("a\ud83d", 2)).toBe("a\ud83d");
    expect(TextBoundary.head("a\ud83db", 2)).toBe("a");
    expect(TextBoundary.tail("\ude00a", 2)).toBe("\ude00a");
    expect(TextBoundary.tail("b\ude00a", 2)).toBe("a");
  }
}
