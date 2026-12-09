package opencode.util;

/**
 * Port of util/src/text-boundary.ts (namespace TextBoundary).
 *
 * Clip text to a budget without ending or starting on half a character. {@code head} and {@code tail} count UTF-16
 * code units, like {@code .length}. The result can be shorter than the budget by the part of the character at the
 * cut, and {@code head("😀", 1)} is empty. Boundaries are code points, not graphemes, and malformed input is kept
 * as it is everywhere except at the cut.
 */
public final class TextBoundary {
  private TextBoundary() {}

  /** The first `limit` code units of `text`, without a high surrogate whose pair the limit cut off. */
  public static String head(String text, int limit) {
    if (text.length() <= limit) return text;
    int code = charCodeAt(text, limit - 1);
    return slice(text, 0, code >= 0xd800 && code <= 0xdbff ? limit - 1 : limit);
  }

  /** The last `limit` code units of `text`, without a low surrogate whose pair the limit cut off. */
  public static String tail(String text, int limit) {
    if (text.length() <= limit) return text;
    int start = text.length() - limit;
    int code = charCodeAt(text, start);
    return slice(text, code >= 0xdc00 && code <= 0xdfff ? start + 1 : start, text.length());
  }

  /** -1 stands for NaN (out of range). */
  private static int charCodeAt(String s, int i) {
    return i < 0 || i >= s.length() ? -1 : s.charAt(i);
  }

  /** JS String.prototype.slice semantics. */
  private static String slice(String s, int start, int end) {
    int len = s.length();
    int a = start < 0 ? Math.max(len + start, 0) : Math.min(start, len);
    int b = end < 0 ? Math.max(len + end, 0) : Math.min(end, len);
    return a >= b ? "" : s.substring(a, b);
  }
}
