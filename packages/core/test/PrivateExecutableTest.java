package opencode.core.util;

import static effect4j.test.Expect.*;

import effect4j.test.Tmp;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Port of core/test/private-executable.test.ts. */
class PrivateExecutableTest {
    static final byte[] bytes = "#!/bin/sh\necho ok\n".getBytes(StandardCharsets.UTF_8);

    static PrivateExecutable.InstallInput input(String root, Boolean replaceInvalid, Callable<byte[]> read) {
        return new PrivateExecutable.InstallInput(root, "tool", "1.0.0", PrivateExecutable.sha256(bytes), read, replaceInvalid);
    }

    static PrivateExecutable.InstallInput input(String root) {
        return input(root, null, () -> bytes);
    }

    @Nested
    class PrivateExecutableInstall {
        @Test
        @DisplayName("installs into a version and hash folder and reuses a valid copy")
        void installsAndReuses() {
            try (Tmp.Dir tmp = Tmp.dir()) {
                String root = tmp.path().resolve("tool").toString();
                String installed = PrivateExecutable.install(input(root));

                expect(tmp.path().relativize(Path.of(installed).getParent()).toString())
                        .toBe(Path.of("tool", "1.0.0-" + PrivateExecutable.sha256(bytes).substring(0, 16)).toString());
                expect(PrivateExecutable.install(input(root, null, () -> {
                            throw new RuntimeException("read");
                        })))
                        .toBe(installed);
            }
        }

        @Test
        @DisplayName("reinstalls a corrupted copy only when asked")
        void reinstallsCorrupted() throws Exception {
            try (Tmp.Dir tmp = Tmp.dir()) {
                String root = tmp.path().resolve("tool").toString();
                String installed = PrivateExecutable.install(input(root));
                Files.writeString(Path.of(installed), "corrupt");

                expect(() -> PrivateExecutable.install(input(root))).toThrow("Cached tool checksum mismatch");
                expect(PrivateExecutable.install(input(root, true, () -> bytes))).toBe(installed);
                expect(Files.readAllBytes(Path.of(installed))).toEqual(bytes);
            }
        }

        @Test
        @DisplayName("rejects embedded bytes that don't match their hash")
        void rejectsEmbeddedMismatch() {
            try (Tmp.Dir tmp = Tmp.dir()) {
                String root = tmp.path().resolve("tool").toString();
                expect(() -> PrivateExecutable.install(
                                input(root, null, () -> "other".getBytes(StandardCharsets.UTF_8))))
                        .toThrow("Embedded tool checksum mismatch");
            }
        }
    }
}
