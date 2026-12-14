package opencode.core;

import static effect4j.test.Expect.expect;

import effect4j.test.Tmp;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.function.Supplier;
import opencode.core.shell.Select;
import opencode.core.shell.Select.Options;
import opencode.core.shell.Select.ResolveInput;
import opencode.core.util.Which;
import opencode.util.FsUtil;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Port of core/test/shell.test.ts (describe "shell"). The upstream test sets {@code process.env.SHELL}; here
 * {@link Select#envShell} is replaced for the duration of each case and {@link Select#reset()} clears the cache, as
 * upstream's {@code withShell} does. Windows-only cases run only on Windows (upstream registers them only there).
 */
@DisplayName("shell")
class ShellTest {

    static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase().startsWith("windows");

    /** Upstream {@code withShell(shell, fn)}. */
    static void withShell(String shell, Runnable fn) {
        Supplier<String> prev = Select.envShell;
        Select.envShell = () -> shell;
        Select.reset();
        try {
            fn.run();
        } finally {
            Select.envShell = prev;
            Select.reset();
        }
    }

    static String resolveConfig() {
        return Select.resolve(new ResolveInput("config"));
    }

    static String resolveCompat() {
        return Select.resolve(new ResolveInput("compat"));
    }

    @Test
    @DisplayName("normalizes shell names")
    void normalizesShellNames() {
        expect(Select.name("/bin/bash")).toBe("bash");
        // A Windows machine's shell path reads the same on any server.
        expect(Select.name("C:/tools/NU.EXE")).toBe("nu");
        expect(Select.name("C:/tools/PWSH.EXE")).toBe("pwsh");
        expect(Select.name("C:\\Program Files\\PowerShell\\7\\pwsh.exe")).toBe("pwsh");
        expect(Select.name("powershell.exe")).toBe("powershell");
    }

    @Test
    @DisplayName("detects login shells")
    void detectsLoginShells() {
        expect(Select.login("/bin/bash")).toBe(true);
        expect(Select.login("C:/tools/pwsh.exe")).toBe(false);
    }

    @Test
    @DisplayName("falls back when configured shell cannot be resolved")
    void fallsBackWhenConfiguredShellCannotBeResolved() {
        withShell(null, () -> {
            String configured = resolveConfig();
            String compatible = resolveCompat();
            expect(Select.resolve(new ResolveInput("config"), "opencode-missing-shell")).toBe(configured);
            expect(Select.resolve(new ResolveInput("compat"), "opencode-missing-shell")).toBe(compatible);
        });
    }

    @Test
    @DisplayName("falls back for terminal-only shells when compatibility is required")
    void fallsBackForTerminalOnlyShells() {
        expect(Select.name(Select.resolve(new ResolveInput("compat"), "fish"))).not.toBe("fish");
        expect(Select.name(Select.resolve(new ResolveInput("compat"), "nu"))).not.toBe("nu");
    }

    @Test
    @DisplayName("builds command args per shell family")
    void buildsCommandArgsPerShellFamily() {
        expect(Select.args("/bin/sh", "echo hi")).toEqual(List.of("-c", "echo hi"));
        expect(Select.args("/usr/bin/fish", "echo hi")).toEqual(List.of("-c", "echo hi"));
        expect(Select.args("/bin/zsh", "echo hi")).toEqual(List.of("+o", "nomatch", "-c", "echo hi"));
        expect(Select.args("/bin/bash", "echo hi")).toEqual(List.of("-c", "echo hi"));
        for (String shell : List.of("pwsh", "powershell", "C:\\Windows\\System32\\WindowsPowerShell\\v1.0\\powershell.exe")) {
            expect(Select.args(shell, "Write-Output hi")).toEqual(List.of(
                    "-NoLogo", "-NoProfile", "-NonInteractive", "-Command", "Write-Output hi"));
        }
    }

    @Test
    @DisplayName("passes an unmatched zsh glob through to the command")
    void passesUnmatchedZshGlobThrough() throws Exception {
        String zsh = Which.which("zsh");
        Assumptions.assumeTrue(zsh != null && !WINDOWS, "zsh is not installed");
        List<String> argv = new java.util.ArrayList<>();
        argv.add(zsh);
        argv.addAll(Select.args(zsh, "echo opencode-missing-*.nope; echo after"));
        Process process = new ProcessBuilder(argv).redirectErrorStream(false).start();
        String stdout = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        int exit = process.waitFor();
        expect(stdout).toBe("opencode-missing-*.nope\nafter\n");
        expect(exit).toBe(0);
    }

    @Test
    @DisplayName("resolves the environment shell without retaining a removed executable")
    void resolvesEnvironmentShellWithoutRetainingRemovedExecutable() throws IOException {
        Assumptions.assumeTrue(!WINDOWS, "symlink shell test is POSIX only");
        withShell(null, () -> {
            try (Tmp.Dir directory = Tmp.dir()) {
                String fallback = Select.environment();
                Path shell = directory.path.resolve("preferred-shell");
                Files.createSymbolicLink(shell, Paths.get("/bin/sh"));
                Select.envShell = () -> shell.toString();
                expect(Select.environment()).toBe(shell.toString());
                expect(resolveConfig()).toBe(shell.toString());
                Files.delete(shell);
                expect(Select.environment()).toBe(fallback);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        });
    }

    @Test
    @DisplayName("rejects blacklisted shells case-insensitively")
    void rejectsBlacklistedShellsCaseInsensitively() {
        Assumptions.assumeTrue(WINDOWS, "Windows-only case");
        withShell("NU.EXE", () -> expect(Select.name(resolveCompat())).not.toBe("nu"));
    }

    @Test
    @DisplayName("normalizes Git Bash shell paths from env")
    void normalizesGitBashShellPathsFromEnv() {
        Assumptions.assumeTrue(WINDOWS, "Windows-only case");
        String shell = "/cygdrive/c/Program Files/Git/bin/bash.exe";
        withShell(shell, () -> expect(resolveConfig()).toBe(FsUtil.windowsPath(shell)));
    }

    @Test
    @DisplayName("resolves /usr/bin/bash from env to Git Bash")
    void resolvesUsrBinBashToGitBash() {
        Assumptions.assumeTrue(WINDOWS, "Windows-only case");
        String bash = Select.gitbash(null, null);
        Assumptions.assumeTrue(bash != null);
        withShell("/usr/bin/bash", () -> {
            expect(resolveCompat()).toBe(bash);
            expect(resolveConfig()).toBe(bash);
        });
    }

    @Test
    @DisplayName("resolves bare bash to Git Bash before PATH")
    void resolvesBareBashToGitBashBeforePath() {
        Assumptions.assumeTrue(WINDOWS, "Windows-only case");
        String bash = Select.gitbash(null, null);
        Assumptions.assumeTrue(bash != null);
        expect(Select.resolve(new ResolveInput("compat"), "bash")).toBe(bash);
        expect(Select.resolve(new ResolveInput("config"), "bash")).toBe(bash);
        withShell("bash", () -> {
            expect(resolveCompat()).toBe(bash);
            expect(resolveConfig()).toBe(bash);
        });
    }

    @Test
    @DisplayName("resolves bare PowerShell shells")
    void resolvesBarePowerShellShells() {
        Assumptions.assumeTrue(WINDOWS, "Windows-only case");
        String shell = Which.which("pwsh");
        if (shell == null) shell = Which.which("powershell");
        Assumptions.assumeTrue(shell != null);
        final String found = shell;
        withShell(Paths.get(found).getFileName().toString(), () -> expect(resolveConfig()).toBe(found));
    }

    @Test
    @DisplayName("resolves a configured app execution alias")
    void resolvesConfiguredAppExecutionAlias() {
        // Store installs of PowerShell 7 are app execution aliases; the fixture that provides one is not ported
        // (it needs a Microsoft Store install), so the case runs only when the caller provides an alias path.
        Assumptions.assumeTrue(WINDOWS, "Windows-only case");
        String alias = System.getenv("OPENCODE_TEST_APP_EXECUTION_ALIAS");
        Assumptions.assumeTrue(alias != null, "no app execution alias configured");
        expect(Select.resolve(new ResolveInput("config"), alias)).toBe(alias);
    }
}
