package opencode.util;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Port of util/src/session-title-fallback.ts (namespace SessionTitleFallback). */
public final class SessionTitleFallback {
  private SessionTitleFallback() {}

  private static final Pattern pattern =
      Pattern.compile("^(New session|Child session) - \\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z\\z");

  private static final DateTimeFormatter ISO =
      DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

  public record Time(double created) {}

  /** interface Info; title and parentID may be null (undefined). */
  public record Info(String title, String parentID, Time time) {}

  /** Supplies the timestamped title required by compatibility surfaces. */
  public static String withTimestampedFallback(Info info) {
    return info.title() != null ? info.title() : fallback(info.parentID(), info.time());
  }

  /** Supplies a compact human label and collapses historical timestamped fallbacks. */
  public static String displayLabel(Info info) {
    return displayLabel(info.title(), info.parentID());
  }

  public static String displayLabel(String title, String parentID) {
    if (title == null || title.isEmpty()) return parentID != null && !parentID.isEmpty() ? "Child session" : "New session";
    Matcher m = pattern.matcher(title);
    return m.find() ? m.group(1) : title;
  }

  /** Recognizes missing and historical root or child fallback titles. */
  public static boolean isFallbackTitle(String title) {
    return title == null || pattern.matcher(title).find();
  }

  /** Recognizes a missing title or the exact root fallback for this session. */
  public static boolean isExactRootFallback(Info info) {
    return info.title() == null || info.title().equals(fallback(null, info.time()));
  }

  private static String fallback(String parentID, Time time) {
    return (parentID != null && !parentID.isEmpty() ? "Child" : "New") + " session - "
        + ISO.format(Instant.ofEpochMilli((long) time.created()));
  }
}
