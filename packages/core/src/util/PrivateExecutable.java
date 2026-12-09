package opencode.core.util;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;

/** Port of util/private-executable.ts. Async upstream functions are blocking here. */
public final class PrivateExecutable {
    private PrivateExecutable() {}

    /** Input of {@link #install}. {@code replaceInvalid} may be null (false). */
    public record InstallInput(
            String root, String name, String version, String sha256, Callable<byte[]> read, Boolean replaceInvalid) {}

    /** Input of {@link #write}. */
    public record WriteInput(String directory, String destination, String name, byte[] bytes, String sha256) {}

    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase().startsWith("windows");

    /**
     * Copies an executable embedded in the release binary into {@code <root>/<version>-<sha16>/<name>}, in directories
     * only the current user can write, and returns its path. A copy already there is checked against {@code sha256}.
     */
    public static String install(InstallInput input) {
        privateDirectory(input.root(), input.name());
        String directory = Path.of(input.root(), input.version() + "-" + input.sha256().substring(0, 16)).toString();
        privateDirectory(directory, input.name());
        String destination = Path.of(directory, WINDOWS ? input.name() + ".exe" : input.name()).toString();
        boolean present;
        if (Boolean.TRUE.equals(input.replaceInvalid())) {
            try {
                present = validateIfPresent(destination, input.sha256(), input.name());
            } catch (RuntimeException e) {
                present = false;
            }
        } else {
            present = validateIfPresent(destination, input.sha256(), input.name());
        }
        if (present) return destination;

        byte[] bytes;
        try {
            bytes = input.read().call();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        if (!sha256(bytes).equals(input.sha256())) throw new IllegalStateException("Embedded " + input.name() + " checksum mismatch");
        return write(new WriteInput(directory, destination, input.name(), bytes, input.sha256()));
    }

    /** Writes bytes to destination through a temporary file and a rename, so no one runs a partly written copy. */
    public static String write(WriteInput input) {
        Path temporary = Path.of(
                input.directory(), input.name() + "." + ProcessHandle.current().pid() + "." + UUID.randomUUID() + ".tmp");
        try {
            try {
                try (FileChannel ch = FileChannel.open(
                        temporary,
                        Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE),
                        permissions("rwx------"))) {
                    ByteBuffer buf = ByteBuffer.wrap(input.bytes());
                    while (buf.hasRemaining()) ch.write(buf);
                    ch.force(true);
                }
                chmod(temporary, "rwxr-xr-x");
                try {
                    try {
                        Files.move(temporary, Path.of(input.destination()), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    } catch (AtomicMoveNotSupportedException e) {
                        Files.move(temporary, Path.of(input.destination()), StandardCopyOption.REPLACE_EXISTING);
                    }
                } catch (IOException error) {
                    if (!validateIfPresent(input.destination(), input.sha256(), input.name())) throw error;
                }
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return validate(input.destination(), input.sha256(), input.name());
    }

    public static void privateDirectory(String directory, String name) {
        try {
            Path dir = Path.of(directory);
            Files.createDirectories(dir, permissions("rwx------"));
            var info = Files.readAttributes(dir, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!info.isDirectory() || info.isSymbolicLink()) throw new IllegalStateException("Unsafe " + name + " directory: " + directory);
            Integer uid = currentUid();
            if (uid != null && !uid.equals(ownerUid(dir))) {
                throw new IllegalStateException(name + " directory is owned by another user: " + directory);
            }
            chmod(dir, "rwx------");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String sha256(String text) {
        return sha256(text.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean validateIfPresent(String file, String expected, String name) {
        try {
            validate(file, expected, name);
            return true;
        } catch (RuntimeException error) {
            if (isMissing(error)) return false;
            throw error;
        }
    }

    private static String validate(String file, String expected, String name) {
        try {
            Path path = Path.of(file);
            var info = Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!info.isRegularFile() || info.isSymbolicLink()) throw new IllegalStateException("Unsafe " + name + " executable: " + file);
            Integer uid = currentUid();
            if (uid != null && !uid.equals(ownerUid(path))) {
                throw new IllegalStateException(name + " executable is owned by another user: " + file);
            }
            if (!sha256(Files.readAllBytes(path)).equals(expected)) {
                throw new IllegalStateException("Cached " + name + " checksum mismatch: " + file);
            }
            chmod(path, "rwxr-xr-x");
            return file;
        } catch (NoSuchFileException e) {
            throw new UncheckedIOException(e);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static boolean isMissing(Throwable error) {
        return error instanceof UncheckedIOException u && u.getCause() instanceof NoSuchFileException;
    }

    private static FileAttribute<?>[] permissions(String rwx) {
        if (WINDOWS) return new FileAttribute<?>[0];
        return new FileAttribute<?>[] {PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString(rwx))};
    }

    private static void chmod(Path path, String rwx) throws IOException {
        if (WINDOWS) return;
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(rwx));
    }

    private static Integer currentUid() {
        if (WINDOWS) return null;
        try {
            Class<?> unix = Class.forName("com.sun.security.auth.module.UnixSystem");
            Object system = unix.getDeclaredConstructor().newInstance();
            return (int) (long) (Long) unix.getMethod("getUid").invoke(system);
        } catch (Throwable e) {
            return null;
        }
    }

    private static Integer ownerUid(Path path) throws IOException {
        return (Integer) Files.getAttribute(path, "unix:uid", LinkOption.NOFOLLOW_LINKS);
    }
}
