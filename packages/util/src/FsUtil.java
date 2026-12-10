package opencode.util;

import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.Separators;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import effect4j.Context;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Layer;
import java.io.IOException;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Port of util/src/fs-util.ts (namespace {@code FSUtil}).
 *
 * <p>The upstream service wraps Effect's {@code FileSystem} platform service (node:fs). Here every operation is a
 * java.nio call, and the platform errors are modelled by {@link PlatformError} with the same {@code reason} tags
 * ({@code NotFound}, {@code AlreadyExists}, {@code PermissionDenied}, {@code Unknown}). The upstream {@code node}
 * graph wiring (util/src/effect/app-node.ts) is not ported; {@link #layer()} is the Java equivalent.
 *
 * <p>Error channels are typed {@code Object} as in the other Java ports. {@code Effect.fn} names are kept in the
 * upstream method names only where they are used for tracing in Java.
 */
public final class FsUtil {
  private FsUtil() {}

  /** Upstream {@code FSUtil.FileSystemError} (a TaggedError with a {@code method} and optional {@code cause}). */
  public static final class FileSystemError extends RuntimeException implements effect4j.Tagged {
    private final String method;
    private final Object cause;

    public FileSystemError(String method, Object cause) {
      super(message(method, cause));
      this.method = method;
      this.cause = cause;
    }

    public String method() {
      return method;
    }

    public Object cause() {
      return cause;
    }

    @Override
    public String _tag() {
      return "FileSystemError";
    }

    private static String message(String method, Object cause) {
      String detail = cause instanceof Throwable t ? t.getMessage() : cause == null ? null : String.valueOf(cause);
      return "Filesystem operation failed: " + method + (detail == null || detail.isEmpty() ? "" : ": " + detail);
    }
  }

  /**
   * The Java form of Effect's {@code PlatformError}: {@code reason} is one of the tags {@code NotFound},
   * {@code AlreadyExists}, {@code PermissionDenied} or {@code Unknown}. {@code code} carries a POSIX-style error code
   * (e.g. {@code EPERM}) when one can be recovered from the cause.
   */
  public static final class PlatformError extends RuntimeException implements effect4j.Tagged {
    private final String reason;
    private final String method;
    private final String path;
    private final String code;

    public PlatformError(String reason, String method, String path, String code, Throwable cause) {
      super(method + " " + path + ": " + reason + (cause == null ? "" : " (" + cause.getMessage() + ")"), cause);
      this.reason = reason;
      this.method = method;
      this.path = path;
      this.code = code;
    }

    /** Effect's {@code reason._tag}. */
    public String reason() {
      return reason;
    }

    public String method() {
      return method;
    }

    public String path() {
      return path;
    }

    /** The {@code code} of the underlying error when it has one, otherwise null. */
    public String code() {
      return code;
    }

    @Override
    public String _tag() {
      return "PlatformError";
    }
  }

  /** Upstream {@code FSUtil.UpOptions}. {@code mode} is "all" or "first" (null means all); {@code type} is "file", "directory" or null. */
  public record UpOptions(List<String> targets, String start, String stop, String mode, String type) {}

  /** The {@code FileSystem.FileInfo} fields used here. {@code type} is "File", "Directory", "SymbolicLink" or "Unknown". */
  public record FileInfo(String type, Long ino, long size, Instant mtime, Instant atime) {}

  /**
   * Upstream {@code FSUtil.Interface}: the platform {@code FileSystem.FileSystem} operations plus the helpers. Every
   * method returns a lazy Effect; the error channel carries {@link PlatformError} or {@link FileSystemError}.
   */
  public interface Interface {
    // ---- FileSystem.FileSystem platform operations
    Effect<FileInfo, Object> stat(String path);

    Effect<Boolean, Object> exists(String path);

    Effect<String, Object> readFileString(String path);

    Effect<byte[], Object> readFile(String path);

    /** {@code flag} is null (create or truncate), "a" (append) or "wx" (exclusive create). */
    Effect<Void, Object> writeFileString(String path, String text, String flag);

    Effect<Void, Object> writeFile(String path, byte[] data);

    Effect<Void, Object> makeDirectory(String path, boolean recursive);

    Effect<Void, Object> rename(String from, String to);

    /** Node's {@code fs.rm} with {@code recursive} and {@code force}. */
    Effect<Void, Object> remove(String path, boolean recursive, boolean force);

    Effect<Void, Object> link(String from, String to);

    Effect<Void, Object> copyFile(String from, String to);

    Effect<Void, Object> utimes(String path, Instant atime, Instant mtime);

    Effect<Void, Object> chmod(String path, int mode);

    /** Entry names (not paths) of a directory. */
    Effect<List<String>, Object> readDirectory(String path);

    // ---- FSUtil helpers
    Effect<Boolean, Object> isDir(String path);

    Effect<Boolean, Object> isFile(String path);

    Effect<Boolean, Object> existsSafe(String path);

    /** Resolves to null when the file is missing or unreadable. */
    Effect<String, Object> readFileStringSafe(String path);

    Effect<Object, Object> readJson(String path);

    Effect<Void, Object> writeJson(String path, Object data, Integer mode);

    Effect<Void, Object> ensureDir(String path);

    /** {@code content} is a String or a byte[]. */
    Effect<Void, Object> writeWithDirs(String path, Object content, Integer mode);

    Effect<String, Object> resolve(String path);

    Effect<List<String>, Object> findUp(String target, String start, String stop);

    Effect<List<String>, Object> up(UpOptions options);

    default Effect<List<String>, Object> up(List<String> targets, String start, String mode) {
      return up(new UpOptions(targets, start, null, mode, null));
    }

    Effect<List<String>, Object> globUp(String pattern, String start, String stop);

    Effect<List<String>, Object> scan(String pattern, Glob.Options options);

    boolean globMatch(String pattern, String filepath);
  }

  /** Upstream {@code FSUtil.Service}. */
  public static final Context.Key<Interface> Service = new Context.Key<>("@opencode/FSUtil", Interface.class);

  /** Upstream {@code FSUtil.layer} (the Java layer needs no platform dependency: it calls java.nio directly). */
  public static Layer<Interface> layer() {
    return Layer.sync(Service, Live::new);
  }

  /** Permission denial, including macOS sandbox and privacy denials that surface as Unknown with an EPERM cause. */
  public static boolean isAccessDenied(PlatformError error) {
    if ("PermissionDenied".equals(error.reason())) return true;
    return "Unknown".equals(error.reason()) && "EPERM".equals(error.code());
  }

  // ------------------------------------------------------------------ pure helpers

  /** Upstream {@code FSUtil.mimeType}: the mime-types lookup, falling back to application/octet-stream. */
  public static String mimeType(String p) {
    String type = URLConnection.guessContentTypeFromName(p);
    return type == null ? "application/octet-stream" : type;
  }

  public static String normalizePath(String p) {
    if (!isWindows()) return p;
    String resolved = Path.of(windowsPath(p)).toAbsolutePath().normalize().toString();
    try {
      return Path.of(resolved).toRealPath().toString();
    } catch (Exception e) {
      return resolved;
    }
  }

  /** Upstream {@code FSUtil.resolve}: path.resolve plus realpath, falling back to the resolved path. */
  public static String resolve(String p) {
    String resolved = Path.of(windowsPath(p)).toAbsolutePath().normalize().toString();
    try {
      return normalizePath(Path.of(resolved).toRealPath().toString());
    } catch (NoSuchFileException | java.nio.file.NotDirectoryException | AccessDeniedException e) {
      return normalizePath(resolved);
    } catch (IOException e) {
      if (e.getMessage() != null && e.getMessage().contains("Operation not permitted")) return normalizePath(resolved);
      throw new java.io.UncheckedIOException(e);
    }
  }

  public static String windowsPath(String p) {
    if (!isWindows()) return p;
    p = drive(p, "^/([a-zA-Z]):(?:[\\\\/]|$)");
    p = drive(p, "^/([a-zA-Z])(?:/|$)");
    p = drive(p, "^/cygdrive/([a-zA-Z])(?:/|$)");
    return drive(p, "^/mnt/([a-zA-Z])(?:/|$)");
  }

  /** Replaces a matched leading drive segment with {@code X:/} (drive upper-cased), as the JS regex replace does. */
  private static String drive(String p, String regex) {
    Matcher m = Pattern.compile(regex).matcher(p);
    if (!m.find()) return p;
    return m.group(1).toUpperCase() + ":/" + p.substring(m.end());
  }

  public static final List<String> ignoredDirectories = List.of("node_modules", ".git", ".venv", "venv", "__pycache__");

  public static final List<String> ignoreGlobs = List.of(
      "node_modules",
      ".git",
      ".venv",
      "venv",
      "__pycache__",
      "**/{node_modules,.git,.venv,venv,__pycache__}/**");

  public static boolean overlaps(String a, String b) {
    return contains(a, b) || contains(b, a);
  }

  /** {@code path.relative(parent, child)} is empty, or relative without climbing out of {@code parent}. */
  public static boolean contains(String parent, String child) {
    Path base = Path.of(parent).toAbsolutePath().normalize();
    Path rel = base.relativize(Path.of(child).toAbsolutePath().normalize());
    String result = rel.toString();
    return result.isEmpty()
        || (!rel.isAbsolute() && !result.equals("..") && !result.startsWith(".." + java.io.File.separator));
  }

  // ------------------------------------------------------------------ implementation

  private static boolean isWindows() {
    return System.getProperty("os.name", "").toLowerCase().startsWith("windows");
  }

  private static final ObjectMapper JSON = new ObjectMapper();

  /** JSON.stringify(data, null, 2): two-space indent, {@code "key": value}. */
  private static final ObjectWriter PRETTY_JSON = JSON.writer(
      new DefaultPrettyPrinter()
          .withObjectIndenter(new DefaultIndenter("  ", "\n"))
          .withArrayIndenter(new DefaultIndenter("  ", "\n"))
          .withSeparators(Separators.createDefaultInstance()
              .withObjectFieldValueSpacing(Separators.Spacing.AFTER)));

  static String dirname(String p) {
    Path parent = Path.of(p).getParent();
    return parent == null ? p : parent.toString();
  }

  static String join(String a, String b) {
    return Path.of(a, b).normalize().toString();
  }

  static PlatformError platformError(String method, String path, Throwable t) {
    if (t instanceof PlatformError pe) return pe;
    String reason;
    String code = null;
    if (t instanceof NoSuchFileException) reason = "NotFound";
    else if (t instanceof FileAlreadyExistsException) reason = "AlreadyExists";
    else if (t instanceof AccessDeniedException) reason = "PermissionDenied";
    else {
      reason = "Unknown";
      if (t instanceof FileSystemException fse && fse.getReason() != null
          && fse.getReason().contains("Operation not permitted")) code = "EPERM";
    }
    return new PlatformError(reason, method, path, code, t);
  }

  /** Runs a blocking java.nio call as an Effect, mapping its exceptions to {@link PlatformError}. */
  private static <A> Effect<A, Object> io(String method, String path, Eff.Body<A> body) {
    return Effect.tryCatch(body, t -> (Object) platformError(method, path, t));
  }

  private static <A> Effect<A, Object> safeRead(Effect<A, Object> eff) {
    return eff.catchAll(error -> error instanceof PlatformError pe
            && ("NotFound".equals(pe.reason()) || isAccessDenied(pe))
        ? Effect.<A, Object>succeed(null)
        : Effect.<A, Object>fail(error));
  }

  static final class Live implements Interface {
    private static boolean isFileType(String type) {
      return "File".equals(type);
    }

    private static boolean isDirType(String type) {
      return "Directory".equals(type);
    }

    @Override
    public Effect<FileInfo, Object> stat(String path) {
      return io("stat", path, () -> {
        BasicFileAttributes attrs = Files.readAttributes(Path.of(path), BasicFileAttributes.class);
        String type = attrs.isDirectory() ? "Directory" : attrs.isRegularFile() ? "File"
            : attrs.isSymbolicLink() ? "SymbolicLink" : "Unknown";
        Long ino = null;
        try {
          Object key = Files.getAttribute(Path.of(path), "unix:ino");
          if (key instanceof Number n) ino = n.longValue();
        } catch (Exception ignored) {
          // not a POSIX file system
        }
        return new FileInfo(type, ino, attrs.size(), attrs.lastModifiedTime().toInstant(),
            attrs.lastAccessTime().toInstant());
      });
    }

    @Override
    public Effect<Boolean, Object> exists(String path) {
      return Effect.sync(() -> Files.exists(Path.of(path)));
    }

    @Override
    public Effect<String, Object> readFileString(String path) {
      return io("readFileString", path, () -> new String(Files.readAllBytes(Path.of(path)), StandardCharsets.UTF_8));
    }

    @Override
    public Effect<byte[], Object> readFile(String path) {
      return io("readFile", path, () -> Files.readAllBytes(Path.of(path)));
    }

    @Override
    public Effect<Void, Object> writeFileString(String path, String text, String flag) {
      return writeBytes("writeFileString", path, text.getBytes(StandardCharsets.UTF_8), flag);
    }

    @Override
    public Effect<Void, Object> writeFile(String path, byte[] data) {
      return writeBytes("writeFile", path, data, null);
    }

    private static Effect<Void, Object> writeBytes(String method, String path, byte[] data, String flag) {
      return io(method, path, () -> {
        OpenOption[] options = "wx".equals(flag)
            ? new OpenOption[] {StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE}
            : "a".equals(flag)
                ? new OpenOption[] {StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.WRITE}
                : new OpenOption[] {StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE};
        Files.write(Path.of(path), data, options);
        return null;
      });
    }

    @Override
    public Effect<Void, Object> makeDirectory(String path, boolean recursive) {
      return io("makeDirectory", path, () -> {
        if (recursive) Files.createDirectories(Path.of(path));
        else Files.createDirectory(Path.of(path));
        return null;
      });
    }

    @Override
    public Effect<Void, Object> rename(String from, String to) {
      return io("rename", from, () -> {
        Files.move(Path.of(from), Path.of(to), StandardCopyOption.REPLACE_EXISTING);
        return null;
      });
    }

    @Override
    public Effect<Void, Object> remove(String path, boolean recursive, boolean force) {
      return io("remove", path, () -> {
        Path p = Path.of(path);
        if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) {
          if (force) return null;
          throw new NoSuchFileException(path);
        }
        if (recursive && Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) {
          try (Stream<Path> walk = Files.walk(p)) {
            List<Path> all = new ArrayList<>();
            walk.forEach(all::add);
            all.sort(Comparator.reverseOrder());
            for (Path entry : all) Files.deleteIfExists(entry);
          }
        } else {
          Files.delete(p);
        }
        return null;
      });
    }

    @Override
    public Effect<Void, Object> link(String from, String to) {
      return io("link", to, () -> {
        Files.createLink(Path.of(to), Path.of(from));
        return null;
      });
    }

    @Override
    public Effect<Void, Object> copyFile(String from, String to) {
      return io("copyFile", from, () -> {
        Files.copy(Path.of(from), Path.of(to), StandardCopyOption.REPLACE_EXISTING);
        return null;
      });
    }

    @Override
    public Effect<Void, Object> utimes(String path, Instant atime, Instant mtime) {
      return io("utimes", path, () -> {
        Files.getFileAttributeView(Path.of(path), BasicFileAttributeView.class).setTimes(
            mtime == null ? null : FileTime.from(mtime),
            atime == null ? null : FileTime.from(atime),
            null);
        return null;
      });
    }

    @Override
    public Effect<Void, Object> chmod(String path, int mode) {
      return io("chmod", path, () -> {
        Set<PosixFilePermission> perms = PosixFilePermissions.fromString(toPosix(mode));
        Files.setPosixFilePermissions(Path.of(path), perms);
        return null;
      });
    }

    private static String toPosix(int mode) {
      StringBuilder sb = new StringBuilder();
      String rwx = "rwxrwxrwx";
      for (int i = 0; i < 9; i++) {
        sb.append((mode & (1 << (8 - i))) != 0 ? rwx.charAt(i) : '-');
      }
      return sb.toString();
    }

    @Override
    public Effect<List<String>, Object> readDirectory(String path) {
      return io("readDirectory", path, () -> {
        List<String> names = new ArrayList<>();
        try (Stream<Path> entries = Files.list(Path.of(path))) {
          entries.forEach(e -> names.add(e.getFileName().toString()));
        }
        return names;
      });
    }

    @Override
    public Effect<Boolean, Object> isDir(String path) {
      return stat(path).orElseSucceed(null).map(info -> info != null && isDirType(info.type()));
    }

    @Override
    public Effect<Boolean, Object> isFile(String path) {
      return stat(path).orElseSucceed(null).map(info -> info != null && isFileType(info.type()));
    }

    @Override
    public Effect<Boolean, Object> existsSafe(String path) {
      return exists(path).orElseSucceed(false);
    }

    @Override
    public Effect<String, Object> readFileStringSafe(String path) {
      return safeRead(readFileString(path));
    }

    @Override
    public Effect<Object, Object> readJson(String path) {
      return readFileString(path).flatMap(text -> Effect.tryCatch(
          () -> JSON.readValue(text, Object.class),
          cause -> (Object) new FileSystemError("readJson", cause)));
    }

    @Override
    public Effect<Void, Object> writeJson(String path, Object data, Integer mode) {
      return Effect.<String, Object>tryCatch(() -> PRETTY_JSON.writeValueAsString(data), t -> t)
          .flatMap(content -> writeFileString(path, content, null))
          .flatMap(v -> mode == null || mode == 0 ? Effect.<Void, Object>succeed(null) : chmod(path, mode));
    }

    @Override
    public Effect<Void, Object> ensureDir(String path) {
      Effect<Void, Object> create = FsUtil.<Void>io("makeDirectory", path, () -> {
        Files.createDirectories(Path.of(path));
        return null;
      });
      return create.catchAll(error -> error instanceof PlatformError pe && "AlreadyExists".equals(pe.reason())
              ? isDir(path).flatMap(exists -> exists
                  ? Effect.<Void, Object>succeed(null)
                  : Effect.<Void, Object>fail(error))
              : Effect.<Void, Object>fail(error));
    }

    @Override
    public Effect<Void, Object> writeWithDirs(String path, Object content, Integer mode) {
      Effect<Void, Object> write = content instanceof String s
          ? writeFileString(path, s, null)
          : writeFile(path, (byte[]) content);
      return write.catchAll(error -> error instanceof PlatformError pe && "NotFound".equals(pe.reason())
              ? makeDirectory(dirname(path), true).flatMap(v -> write)
              : Effect.<Void, Object>fail(error))
          .flatMap(v -> mode == null || mode == 0 ? Effect.<Void, Object>succeed(null) : chmod(path, mode));
    }

    @Override
    public Effect<String, Object> resolve(String input) {
      return Effect.fnUntraced(() -> FsUtil.resolve(input));
    }

    @Override
    public Effect<List<String>, Object> findUp(String target, String start, String stop) {
      return up(new UpOptions(List.of(target), start, stop, null, null));
    }

    @Override
    public Effect<List<String>, Object> up(UpOptions options) {
      return Effect.fnUntraced(() -> {
        List<String> result = new ArrayList<>();
        String current = options.start();
        while (true) {
          for (String target : options.targets()) {
            String search = join(current, target);
            boolean found;
            if ("file".equals(options.type())) found = Eff.await(isFile(search));
            else if ("directory".equals(options.type())) found = Eff.await(isDir(search));
            else found = Eff.await(exists(search));
            if (found) {
              result.add(search);
              if ("first".equals(options.mode())) return result;
            }
          }
          if (options.stop() != null && opencode.util.Path.sameDirectory(options.stop(), current)) break;
          String parent = dirname(current);
          if (parent.equals(current)) break;
          current = parent;
        }
        return result;
      });
    }

    @Override
    public Effect<List<String>, Object> globUp(String pattern, String start, String stop) {
      return Effect.fnUntraced(() -> {
        List<String> result = new ArrayList<>();
        String current = start;
        while (true) {
          List<String> matches = Eff.await(scan(pattern,
                  new Glob.Options(current, true, "file", true, null, null))
              .orElseSucceed(List.of()));
          result.addAll(matches);
          if (stop != null && opencode.util.Path.sameDirectory(stop, current)) break;
          String parent = dirname(current);
          if (parent.equals(current)) break;
          current = parent;
        }
        return result;
      });
    }

    @Override
    public Effect<List<String>, Object> scan(String pattern, Glob.Options options) {
      return Effect.tryCatch(() -> Glob.scan(pattern, options),
          cause -> (Object) new FileSystemError("glob", cause));
    }

    @Override
    public boolean globMatch(String pattern, String filepath) {
      return Glob.match(pattern, filepath);
    }
  }
}
