package opencode.util;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Port of util/src/session-mention.ts. */
public final class SessionMention {
  private SessionMention() {}

  /** type SessionMention = { id: `ses_${string}` } */
  public record Mention(String id) {}

  /** Element returned by {@link #sessionMentions}. */
  public record Match(String id, String text, int start, int end) {}

  // Match complete generated IDs only, including while an assistant is streaming one.
  private static final Pattern pattern =
      Pattern.compile("(?<![\\w/:@-])(?:@session:)?(ses_[A-Za-z0-9]{26})(?![\\w/-])");

  public static List<Match> sessionMentions(String text) {
    List<Match> out = new ArrayList<>();
    Matcher m = pattern.matcher(text);
    while (m.find()) out.add(new Match(m.group(1), m.group(0), m.start(), m.end()));
    return out;
  }

  /** Returns null for upstream's undefined. */
  public static Mention parseSessionMention(String text) {
    List<Match> all = sessionMentions(text);
    Match match = all.isEmpty() ? null : all.get(0);
    return match != null && match.text().equals(text) ? new Mention(match.id()) : null;
  }

  /** Parses a direct session ID query (raw `ses_...` or `@session:ses_...`) for lookup inputs. Null = undefined. */
  public static String parseSessionID(String text) {
    String trimmed = jsTrim(text);
    if (trimmed.isEmpty()) return null;
    Mention mention = parseSessionMention(trimmed);
    if (mention != null) return mention.id();
    if (trimmed.length() > 20 && trimmed.startsWith("ses_") && !hasWhitespace(trimmed)) return trimmed;
    return null;
  }

  public static String serializeSessionMention(Mention mention) {
    return "@session:" + mention.id();
  }

  private static boolean isJsSpace(char c) {
    return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '﻿';
  }

  private static boolean hasWhitespace(String s) {
    for (int i = 0; i < s.length(); i++) if (isJsSpace(s.charAt(i))) return true;
    return false;
  }

  private static String jsTrim(String s) {
    int a = 0, b = s.length();
    while (a < b && isJsSpace(s.charAt(a))) a++;
    while (b > a && isJsSpace(s.charAt(b - 1))) b--;
    return s.substring(a, b);
  }
}
