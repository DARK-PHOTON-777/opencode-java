package opencode.util;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Port of util/src/path.ts. {@code undefined} results are {@link Optional#empty()}; a missing path is {@code null}. */
public final class Path {
  private Path() {}

  public record MachinePath(String machine, String path) {}

  public record LineRange(int start, int end) {}

  public record PathLineSuffix(String path, Optional<LineRange> selection) {}

  private static final Pattern TRAILING_SEP = Pattern.compile("[/\\\\]+\\z");

  public static String getFilename(String path) {
    if (path == null || path.isEmpty()) return "";
    String trimmed = TRAILING_SEP.matcher(path).replaceAll("");
    int index = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
    return trimmed.substring(index + 1);
  }

  public static String getDirectory(String path) {
    if (path == null || path.isEmpty()) return "";
    String trimmed = TRAILING_SEP.matcher(path).replaceAll("");
    String[] parts = trimmed.split("[/\\\\]", -1);
    return String.join("/", java.util.Arrays.copyOfRange(parts, 0, parts.length - 1)) + "/";
  }

  public static String getFilenameTruncated(String path) {
    return getFilenameTruncated(path, 20);
  }

  public static String getFilenameTruncated(String path, int maxLength) {
    String filename = getFilename(path);
    if (filename.length() <= maxLength) return filename;
    int lastDot = filename.lastIndexOf('.');
    String extension = lastDot <= 0 ? "" : filename.substring(lastDot);
    int available = maxLength - extension.length() - 1;
    if (available <= 0) return filename.substring(0, Math.max(0, maxLength - 1)) + "…";
    return filename.substring(0, available) + "…" + extension;
  }

  public static String truncateMiddle(String text) {
    return truncateMiddle(text, 20);
  }

  public static String truncateMiddle(String text, int maxLength) {
    if (maxLength <= 0) return "";
    if (text.length() <= maxLength) return text;
    int available = maxLength - 1;
    int start = (int) Math.ceil(available / 2.0);
    int end = available / 2;
    if (end <= 0) return text.substring(0, start) + "…";
    return text.substring(0, start) + "…" + text.substring(text.length() - end);
  }

  private static boolean isDrive(String value) {
    if (value.length() != 2) return false;
    char code = value.charAt(0);
    return value.charAt(1) == ':' && ((code >= 65 && code <= 90) || (code >= 97 && code <= 122));
  }

  private static String trimTrailingSlashes(String value) {
    for (int i = value.length() - 1; i >= 0; i--) {
      if (value.charAt(i) != '/') return value.substring(0, i + 1);
    }
    return "";
  }

  private static boolean isWindowsPath(String value) {
    return (value.length() > 1 && value.charAt(1) == ':') || value.startsWith("\\\\");
  }

  /** A comparable form of a directory path: forward slashes for Windows paths, no trailing slash except on roots. */
  public static String comparablePath(String path) {
    String value = isWindowsPath(path) ? path.replace("\\", "/") : path;
    String trimmed = trimTrailingSlashes(value);
    if (trimmed.isEmpty() && value.startsWith("/")) return "/";
    if (isDrive(trimmed)) return trimmed + "/";
    return trimmed;
  }

  private static final Pattern DRIVE_PREFIX = Pattern.compile("^[a-z]:/", Pattern.CASE_INSENSITIVE);

  /** Like {@link #comparablePath}, plus case-insensitive normalization for Windows drive and UNC paths. */
  public static String comparablePathKey(String path) {
    String key = comparablePath(path);
    return DRIVE_PREFIX.matcher(key).find() || key.startsWith("//") ? key.toLowerCase() : key;
  }

  /** {@code child} is {@code parent} or inside it. Windows drive and UNC paths compare case-insensitively. */
  public static boolean containsDirectory(String parent, String child) {
    String root = comparablePathKey(parent);
    String target = comparablePathKey(child);
    return target.equals(root) || target.startsWith(root.endsWith("/") ? root : root + "/");
  }

  public static boolean sameDirectory(String a, String b) {
    return containsDirectory(a, b) && containsDirectory(b, a);
  }

  private static final Pattern MACHINE_NAME = Pattern.compile("^[a-z][a-z0-9-]{1,62}\\z");
  private static final Pattern WORKSPACE_ID = Pattern.compile("^wrk_[A-Za-z0-9_-]+\\z");
  private static final Pattern DOUBLE_SEP = Pattern.compile("^[\\\\/]{2}");
  private static final Pattern WORKSPACE_REST = Pattern.compile("^(?:/|~(?:\\z|/))");
  private static final Pattern MACHINE_REST = Pattern.compile("^(?:/|~(?:\\z|[\\\\/])|[A-Za-z]:[\\\\/])");

  /**
   * Splits a machine path, {@code gpu:/work/a.png}, {@code gpu:~/a.png} or {@code win:C:\a.png}, or a workspace one,
   * {@code wrk_…:/a.png}, into its machine and path, as the server's {@code EnvironmentPath.parse} reads it.
   */
  public static Optional<MachinePath> parseMachinePath(String text) {
    int colon = text.indexOf(':');
    if (colon <= 1) return Optional.empty();
    String machine = text.substring(0, colon);
    String path = text.substring(colon + 1);
    if (machine.equals("local") || DOUBLE_SEP.matcher(path).find()) return Optional.empty();
    boolean bad = WORKSPACE_ID.matcher(machine).find()
        ? !WORKSPACE_REST.matcher(path).find()
        : !MACHINE_NAME.matcher(machine).find() || !MACHINE_REST.matcher(path).find();
    if (bad) return Optional.empty();
    return Optional.of(new MachinePath(machine, path));
  }

  public static boolean isMachinePath(String text) {
    return parseMachinePath(text).isPresent();
  }

  private static final Pattern WINDOWS_REST = Pattern.compile("^(?:[A-Za-z]:|~\\\\)");

  public static Optional<String> machineFileURL(String server, String text) {
    return machineFileURL(server, text, "read");
  }

  /** The server URL that reads a machine file, or lists a machine directory, with Windows separators as {@code /}. */
  public static Optional<String> machineFileURL(String server, String text, String action) {
    Optional<MachinePath> parsed = parseMachinePath(text);
    if (parsed.isEmpty()) return Optional.empty();
    String p = parsed.get().path();
    String path = WINDOWS_REST.matcher(p).find() ? p.replace("\\", "/") : p;
    String query = "path=" + URLEncoder.encode(parsed.get().machine() + ":" + path, StandardCharsets.UTF_8);
    return Optional.of(server.replaceAll("/+\\z", "") + "/api/experimental/machine/file/" + action + "?" + query);
  }

  private static String encodeURIComponent(String s) {
    StringBuilder out = new StringBuilder();
    for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
      int c = b & 0xff;
      if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || "-_.!~*'()".indexOf(c) >= 0)
        out.append((char) c);
      else out.append('%').append(String.format("%02X", c));
    }
    return out.toString();
  }

  private static final Pattern DRIVE_START = Pattern.compile("^[A-Za-z]:");
  private static final Pattern DRIVE_SEGMENT = Pattern.compile("^[A-Za-z]:\\z");

  public static String encodeFilePath(String filepath) {
    // Normalize Windows paths: convert backslashes to forward slashes
    String normalized = filepath.replace("\\", "/");
    // Handle Windows absolute paths (D:/path -> /D:/path for proper file:// URLs)
    String rooted = DRIVE_START.matcher(normalized).find() ? "/" + normalized : normalized;
    // Encode each segment, keeping the colon in Windows drive letters (`/C:/...`).
    String[] segments = rooted.split("/", -1);
    StringBuilder out = new StringBuilder();
    for (int i = 0; i < segments.length; i++) {
      if (i > 0) out.append('/');
      out.append(i == 1 && DRIVE_SEGMENT.matcher(segments[i]).find() ? segments[i] : encodeURIComponent(segments[i]));
    }
    return out.toString();
  }

  private static final double MAX_LINE_NUMBER = 1_000_000;

  private static final Pattern lineHashPattern =
      Pattern.compile("^#L(\\d+)(?:C\\d+)?(?:-L?(\\d+)(?:C\\d+)?)?\\z", Pattern.CASE_INSENSITIVE);
  private static final Pattern lineHashSuffixPattern =
      Pattern.compile("^(.*?)#L(\\d+)(?:C\\d+)?(?:-L?(\\d+)(?:C\\d+)?)?\\z", Pattern.CASE_INSENSITIVE);
  private static final Pattern lineColonSuffixPattern =
      Pattern.compile("^(.*?):(\\d+)(?::\\d+)?(?:-(\\d+)(?::\\d+)?)?:?\\z");
  private static final Pattern SINGLE_LETTER = Pattern.compile("^[a-z]:?\\z", Pattern.CASE_INSENSITIVE);

  private static Optional<LineRange> toLineRange(double first, double second) {
    if (first < 1 || second < 1 || first > MAX_LINE_NUMBER || second > MAX_LINE_NUMBER) return Optional.empty();
    return Optional.of(new LineRange((int) Math.min(first, second), (int) Math.max(first, second)));
  }

  public static boolean isLineRangeHash(String hash) {
    return lineHashPattern.matcher(hash).find();
  }

  public static PathLineSuffix parsePathLineSuffix(String input) {
    Matcher hashMatch = lineHashSuffixPattern.matcher(input);
    if (hashMatch.find()) {
      double first = Double.parseDouble(hashMatch.group(2));
      double second = hashMatch.group(3) != null ? Double.parseDouble(hashMatch.group(3)) : first;
      return new PathLineSuffix(hashMatch.group(1), toLineRange(first, second));
    }

    Matcher colonMatch = lineColonSuffixPattern.matcher(input);
    if (colonMatch.find() && !SINGLE_LETTER.matcher(colonMatch.group(1)).find()) {
      double first = Double.parseDouble(colonMatch.group(2));
      double second = colonMatch.group(3) != null ? Double.parseDouble(colonMatch.group(3)) : first;
      return new PathLineSuffix(colonMatch.group(1), toLineRange(first, second));
    }

    return new PathLineSuffix(input, Optional.empty());
  }
}
