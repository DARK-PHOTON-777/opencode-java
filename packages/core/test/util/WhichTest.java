package opencode.core.util;

import static effect4j.test.Expect.*;

import effect4j.test.Tmp;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Port of core/test/util/which.test.ts. */
class WhichTest {
    static final boolean WIN32 = System.getProperty("os.name", "").toLowerCase().startsWith("windows");

    // fixture/app-execution-alias.ts: only a Microsoft Store app installed for the user provides one (windows only).
    record Alias(String dir, String name, String file) {}

    static Alias appExecutionAlias() {
        String local = System.getenv("LOCALAPPDATA");
        if (!WIN32 || local == null) return null;
        Path dir = Path.of(local, "Microsoft", "WindowsApps");
        if (!Files.exists(dir)) return null;
        try (var entries = Files.list(dir)) {
            return entries.filter(e -> e.getFileName().toString().toLowerCase().endsWith(".exe"))
                    .filter(Files::isSymbolicLink)
                    .findFirst()
                    .map(e -> new Alias(dir.toString(), e.getFileName().toString(), e.toString()))
                    .orElse(null);
        } catch (IOException e) {
            return null;
        }
    }

    static final Alias alias = appExecutionAlias();

    static String cmd(Path dir, String name, boolean exec) throws IOException {
        String ext = WIN32 ? ".cmd" : "";
        Path file = dir.resolve(name + ext);
        Files.writeString(file, WIN32 ? "@echo off\r\n" : "#!/bin/sh\n");
        if (!WIN32) Files.setPosixFilePermissions(file, PosixFilePermissions.fromString(exec ? "rwxr-xr-x" : "rw-r--r--"));
        return file.toString();
    }

    static String cmd(Path dir, String name) throws IOException {
        return cmd(dir, name, true);
    }

    static Map<String, String> env(String PATH) {
        Map<String, String> m = new HashMap<>();
        m.put("PATH", PATH);
        m.put("PATHEXT", System.getenv("PATHEXT"));
        return m;
    }

    static Map<String, String> envPath(String Path) {
        Map<String, String> m = new HashMap<>();
        m.put("Path", Path);
        String ext = System.getenv("PathExt") != null ? System.getenv("PathExt") : System.getenv("PATHEXT");
        m.put("PathExt", ext);
        return m;
    }

    static void same(String a, String b) {
        if (WIN32) {
            expect(a == null ? null : a.toLowerCase()).toBe(b.toLowerCase());
            return;
        }
        expect(a).toBe(b);
    }

    @Nested
    class UtilWhich {
        @Test
        @DisplayName("returns null when command is missing")
        void missing() {
            expect(Which.which("opencode-missing-command-for-test")).toBeNull();
        }

        @Test
        @DisplayName("uses first PATH match")
        void firstMatch() throws Exception {
            try (Tmp.Dir tmp = Tmp.dir()) {
                Path a = tmp.path().resolve("a");
                Path b = tmp.path().resolve("b");
                Files.createDirectory(a);
                Files.createDirectory(b);
                String first = cmd(a, "dupe");
                cmd(b, "dupe");

                same(Which.which("dupe", env(a + File.pathSeparator + b)), first);
            }
        }

        @Test
        @DisplayName("returns null for non-executable file on unix")
        void nonExecutable() throws Exception {
            if (WIN32) return;

            try (Tmp.Dir tmp = Tmp.dir()) {
                Path bin = tmp.path().resolve("bin");
                Files.createDirectory(bin);
                cmd(bin, "noexec", false);

                expect(Which.which("noexec", env(bin.toString()))).toBeNull();
            }
        }

        @Test
        @DisplayName("uses PATHEXT on windows")
        void pathext() throws Exception {
            if (!WIN32) return;

            try (Tmp.Dir tmp = Tmp.dir()) {
                Path bin = tmp.path().resolve("bin");
                Files.createDirectory(bin);
                Path file = bin.resolve("pathext.CMD");
                Files.writeString(file, "@echo off\r\n");

                Map<String, String> e = new HashMap<>();
                e.put("PATH", bin.toString());
                e.put("PATHEXT", ".CMD");
                expect(Which.which("pathext", e)).toBe(file.toString());
            }
        }

        // Skipped where no Microsoft Store app is installed for the user; see the fixture.
        @Test
        @DisplayName("finds a Microsoft Store app execution alias on windows")
        void executionAlias() {
            Assumptions.assumeTrue(alias != null);
            String stem = alias.name().replaceFirst("\\.[^.]*$", "");
            same(Which.which(stem, env(alias.dir())), alias.file());
        }

        @Test
        @DisplayName("uses Windows Path casing fallback")
        void pathCasing() throws Exception {
            if (!WIN32) return;

            try (Tmp.Dir tmp = Tmp.dir()) {
                Path bin = tmp.path().resolve("bin");
                Files.createDirectory(bin);
                String file = cmd(bin, "mixed");

                same(Which.which("mixed", envPath(bin.toString())), file);
            }
        }
    }
}
