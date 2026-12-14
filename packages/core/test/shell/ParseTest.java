package opencode.core.shell;

import static effect4j.test.Expect.expect;

import effect4j.test.T;
import java.nio.file.Paths;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import opencode.core.shell.Parse.Command;
import opencode.core.shell.Parse.Options;
import opencode.core.shell.Parse.Result;

/** Port of core/test/shell-parse.test.ts (describe "ShellParse"). */
@DisplayName("ShellParse")
class ParseTest {

    static Result scan(String command, String shell, String cwd) {
        return T.run(Parse.scan(command, shell, cwd, null));
    }

    static Result scan(String command, String shell, String cwd, Options options) {
        return T.run(Parse.scan(command, shell, cwd, options));
    }

    static Command c(String resource, String save) {
        return new Command(resource, save);
    }

    static final Options NO_HOME_POSIX = new Options(null, true, false);
    static final Options NO_HOME_WIN = new Options(null, true, true);

    @Test
    @DisplayName("splits bash commands and derives reusable prefixes")
    void splitsBashCommands() {
        Result result = scan("git status && npm run test -- --watch", "/bin/bash", "/workspace");
        expect(result).toEqual(new Result(List.of(
                c("git status", "git status *"),
                c("npm run test -- --watch", "npm run test *")), List.of()));
    }

    @Test
    @DisplayName("rejects malformed syntax with an explicit scanner error")
    void rejectsMalformedSyntax() {
        Parse.OpaqueError error = T.fail(Parse.scan("echo \"", "/bin/bash", "/workspace", null));
        expect(error.message()).toStartWith("Portable shell scanner cannot analyze command");
    }

    @Test
    @DisplayName("preserves command resources and directories across compound forms")
    void preservesCompoundForms() {
        List<String> commands = List.of(
                "git status && npm run test -- --watch",
                "echo $(curl evil | sed s/x/y/)",
                "cd /tmp/$USER && git status",
                "if true; then printf yes; else printf no; fi",
                "if true; then export X=$(printf value); unset X; fi",
                "if export X=$(printf value); then printf done; fi",
                "export X=value >$(printf output)",
                "echo $((1 + 1))",
                "cd ~; cd src&&cd ..; pwd");
        for (String command : commands) {
            Result scanned = scan(command, "/bin/bash", "/workspace");
            expect(scanned.commands().size()).toBeGreaterThan(0);
        }
    }

    @Test
    @DisplayName("handles heredocs with the command permission resource")
    void handlesHeredocs() {
        String command = "cat <<'EOF'\nstatic body\nEOF";
        expect(scan(command, "/bin/bash", "/workspace")).toEqual(
                new Result(List.of(c(command, "cat *")), List.of()));
    }

    @ParameterizedTest(name = "keeps source-shaped command heads under shell authorization: {0}")
    @ValueSource(strings = {"c\"\\d\" relative", "'cd' /tmp", "c''d /tmp", "c\\\nd /tmp"})
    @DisplayName("keeps source-shaped command heads under shell authorization")
    void keepsSourceShapedHeads(String command) {
        Result scanned = scan(command, "/bin/bash", "/workspace");
        expect(scanned.commands().stream().map(Command::resource).toList()).toEqual(List.of(command));
        expect(scanned.directories()).toEqual(List.of());
    }

    @ParameterizedTest(name = "preserves declaration permission behavior for {0} without hiding nested commands")
    @ValueSource(strings = {"declare", "typeset", "export", "readonly", "local", "unset", "unsetenv"})
    @DisplayName("preserves declaration permission behavior for %s without hiding nested commands")
    void preservesDeclarationBehavior(String name) {
        for (String command : List.of(name + " X", name + " \"$(printf X)\"; git status")) {
            Result scanned = scan(command, "/bin/bash", "/workspace");
            expect(scanned.commands()).toEqual(command.contains("$(")
                    ? List.of(c("printf X", "printf *"), c("git status", "git status *"))
                    : List.of());
        }
        for (String command : List.of("\"" + name + "\" X", "FOO=bar " + name + " X",
                "command " + name + " X", ">" + name + ".txt " + name + " X")) {
            Result scanned = scan(command, "/bin/bash", "/workspace");
            expect(scanned.commands()).toHaveLength(1);
        }
    }

    @Test
    @DisplayName("declaration filtering retains directory checks inside command substitutions")
    void declarationFilteringRetainsDirectoryChecks() {
        String command = "export X=$(cd /outside; printf value)";
        expect(scan(command, "/bin/bash", "/workspace")).toEqual(
                new Result(List.of(c("printf value", "printf *")), List.of("/outside")));
    }

    @Test
    @DisplayName("does not treat PowerShell commands as Bash declarations")
    void doesNotTreatPowerShellAsBash() {
        expect(scan("export X; unset X", "pwsh", "/workspace")).toEqual(new Result(List.of(
                c("export X", "export *"),
                c("unset X", "unset *")), List.of()));
    }

    @Test
    @DisplayName("splits PowerShell commands case-insensitively")
    void splitsPowerShellCaseInsensitively() {
        Result result = scan("Get-ChildItem; Write-Output 'done'",
                "C:\\Program Files\\PowerShell\\7\\pwsh.exe", "C:\\workspace");
        expect(result.commands()).toEqual(List.of(
                c("Get-ChildItem", "Get-ChildItem *"),
                c("Write-Output 'done'", "Write-Output *")));
    }

    @Test
    @DisplayName("does not permission directory changes separately")
    void doesNotPermissionDirectoryChanges() {
        expect(scan("cd 'src dir' && git status", "/bin/bash", "/workspace")).toEqual(
                new Result(List.of(c("git status", "git status *")), List.of("src dir")));
    }

    @Test
    @DisplayName("extracts static directory targets across escapes, end-of-options, literal dollars, and precommands")
    void extractsStaticDirectoryTargets() {
        Result escaped = scan("cd .\\./outside && cd escaped\\ space && cd '../$literal' && cd \"../\\$literal2\" && cd before\\\nafter",
                "/bin/bash", "/workspace");
        expect(escaped.directories()).toEqual(List.of("../outside", "escaped space", "../$literal", "../$literal2", "beforeafter"));

        Result dashArgs = scan("cd -P /first && cd -- -/../../../etc && cd -", "/bin/bash", "/workspace");
        expect(dashArgs.directories()).toEqual(List.of("/first", "-/../../../etc"));

        Result wrapped = scan("command cd /outside; builtin cd /elsewhere; command -v cd", "/bin/bash", "/workspace");
        expect(wrapped).toEqual(new Result(List.of(
                c("command cd /outside", "command *"),
                c("builtin cd /elsewhere", "builtin *"),
                c("command -v cd", "command *")), List.of("/outside", "/elsewhere")));

        Result rootHome = scan("cd ~root/secret && cd '~root'", "/bin/bash", "/workspace");
        expect(rootHome.directories()).toEqual(List.of("/root/secret", "~root"));

        Result tildeForms = scan("cd ~+/../outside && cd ~- && cd ~+1 && cd ~0 && cd ~__opencode_nonexistent_user__",
                "/bin/bash", "/workspace");
        expect(tildeForms.directories()).toEqual(List.of("/outside"));
        expect(tildeForms.commands()).toEqual(List.of(
                c("cd ~-", "cd *"),
                c("cd ~+1", "cd *"),
                c("cd ~0", "cd *"),
                c("cd ~__opencode_nonexistent_user__", "cd *")));

        Result dynamicCd = scan("cd {..,x} && cd .[.] && cd .? && cd $'\\x2e'[.] && cd '.[.]'", "/bin/bash", "/workspace");
        expect(dynamicCd.directories()).toEqual(List.of(".[.]"));
        expect(dynamicCd.commands()).toEqual(List.of(
                c("cd {..,x}", "cd *"),
                c("cd .[.]", "cd *"),
                c("cd .?", "cd *"),
                c("cd $'\\x2e'[.]", "cd *")));

        Result nobodyHome = scan("cd ~nobody", "/bin/bash", "/workspace");
        expect(nobodyHome.directories()).toHaveLength(1);
        expect(nobodyHome.directories().get(0)).not.toBe(Paths.get("/home", "nobody").toString());
    }

    @Test
    @DisplayName("retains commandless redirects, redirected declarations, and PowerShell method calls as permission resources")
    void retainsRedirectsAndMethodCalls() {
        expect(scan(">> ~/.zshrc <<< 'x'; export -p > ~/.bashrc", "/bin/zsh", "/workspace")).toEqual(new Result(List.of(
                c(">> ~/.zshrc <<< 'x'", ">> *"),
                c("export -p > ~/.bashrc", "export *")), List.of()));

        expect(scan("[IO.File]::Delete(\"C:\\victim\"); $proc.Kill(); \"x\" >> ~/.bashrc", "pwsh", "C:\\workspace"))
                .toEqual(new Result(List.of(
                        c("[IO.File]::Delete(\"C:\\victim\")", "[IO.File]::Delete(*"),
                        c("$proc.Kill()", "$proc.Kill(*"),
                        c("\"x\" >> ~/.bashrc", "\"x\" *")), List.of()));
    }

    @Test
    @DisplayName("extracts PowerShell directory parameters")
    void extractsPowerShellDirectoryParameters() {
        Result result = scan("Set-Location -LiteralPath '..\\outside'; Get-ChildItem", "pwsh", "C:\\workspace");
        expect(result.directories()).toEqual(List.of("..\\outside"));
    }

    @Test
    @DisplayName("expands deterministic directory variables")
    void expandsDeterministicDirectoryVariables() {
        Result bash = scan("cd ~/src", "/bin/bash", "/workspace");
        expect(bash.directories()).toEqual(List.of(Paths.get(System.getProperty("user.home"), "src").toString()));

        Result backslash = scan("cd '~\\src'", "/bin/bash", "/workspace");
        expect(backslash.directories()).toEqual(List.of("~\\src"));

        Result powershell = scan("Set-Location \"$PWD/src\"; Set-Location $PSHOME", "/usr/local/bin/pwsh", "/workspace");
        expect(powershell.directories()).toEqual(List.of("/workspace/src", "/usr/local/bin"));
    }

    @Test
    @DisplayName("does not leak host home or host path rules when home is null")
    void doesNotLeakHostHome() {
        Result posix = scan("cd ~/src && cd '~'", "sh", "/workspace", NO_HOME_POSIX);
        expect(posix.directories()).toEqual(List.of("~/src", "./~"));

        Result ps = scan("Set-Location \"$PWD/sub\"; Set-Location $HOME; Set-Location $env:USERPROFILE",
                "pwsh", "C:\\work", NO_HOME_WIN);
        expect(ps.directories()).toEqual(List.of("C:\\work/sub"));
    }
}
