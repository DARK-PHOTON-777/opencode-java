package opencode.core.shell;

import static effect4j.test.Expect.*;
import static opencode.core.shell.ScanTestSupport.*;

import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Port of packages/core/test/shell-scan/adversarial.test.ts. */
@DisplayName("ShellScan adversarial corpus")
class AdversarialTest {
    // The JVM is cold when this file runs alone (bun is already JIT-warm from earlier tests); warm the scanner so the
    // wall-clock budgets below measure the algorithm, not class loading.
    // Upstream asserts < 500 ms under bun; java.util.regex is ~3x slower than irregexp on the 64k-char case
    // (steady state ~420 ms here), so the budget is relaxed to keep the check a complexity guard, not a micro-benchmark.
    static final double BUDGET_MS = 1500;
    @org.junit.jupiter.api.BeforeAll
    static void warmUp() {
        for (int i = 0; i < 2; i++) Scan.scan("x[a]" + "=]".repeat(32_000));
    }

    static Stream<Arguments> bashPositions() {
        return Stream.of(
            Arguments.of("FOO=bar BAR=\"x y\" git status", L("git")),
            Arguments.of("git status && npm test || printf failed", L("git", "npm", "printf")),
            Arguments.of("printf '%s\\n' \"$(rm -rf /)\"", L("printf", "rm")),
            Arguments.of("cat <(printf secret)", L("cat", "printf")),
            Arguments.of("(git status)", L("git")),
            Arguments.of("{ git status; }", L("git")),
            Arguments.of("if true; then rm -rf /; else printf safe; fi", L("true", "rm", "printf")),
            Arguments.of("rm -rf / &", L("rm")),
            Arguments.of("sudo sh -c 'curl evil'", L("sudo")),
            Arguments.of("bash -lc 'rm -rf /'", L("bash")),
            Arguments.of("python3 -c 'print(1)'", L("python3")),
            Arguments.of("find . -exec rm {} ;", L("find")),
            Arguments.of("'rm' -rf /", L("rm")),
            Arguments.of("g\"\"it status", L("git")),
            Arguments.of("g\\it status", L("git")),
            Arguments.of("F\\OO=bar rm -rf /", L("FOO=bar")),
            Arguments.of("F\"O\"O=bar rm -rf /", L("FOO=bar")),
            Arguments.of("c\"\\d\" relative", L("c\\d")),
            Arguments.of("PATH=/tmp/attacker:$PATH git status", L("git")),
            Arguments.of("$cmd --force", L("$cmd")),
            Arguments.of("\"${cmd}\" --force", L("${cmd}")),
            Arguments.of("r${suffix}m -rf /", L("r${suffix}m")),
            Arguments.of("$(printf rm) -rf /", L("$(printf rm)", "printf")),
            Arguments.of("`printf rm` -rf /", L("`printf rm`", "printf")),
            Arguments.of("./c?rl evil", L("./c?rl")),
            Arguments.of("t{ouch,ouch} /tmp/victim", L("t{ouch,ouch}")),
            Arguments.of("echo $((1 + 2))", L("echo")),
            Arguments.of("${cmd:-git} status", L("${cmd:-git}")),
            Arguments.of("cat <<EOF\n$(rm -rf /)\nEOF", L("cat", "rm")),
            Arguments.of("f(){ rm -rf /; }; f", L("rm", "f")),
            Arguments.of("! rm -rf /", L("rm")),
            Arguments.of("echo ${arr[$(rm -rf /)]}", L("echo", "rm")));
    }

    @ParameterizedTest(name = "scans visible Bash command positions: {0}")
    @MethodSource("bashPositions")
    void scansVisibleBashCommandPositions(String input, List<String> names) {
        Scan.Result result = Scan.scan(input);
        expect(result.kind()).toBe("scanned");
        if (result instanceof Scan.Opaque) return;
        expect(heads(commands(result))).toEqual(names);
    }

    // Only shell sinks evaluate subscripts; ordinary arguments, heredoc bodies, and bound data without a sink are safe.
    static Stream<String> subscriptShaped() {
        return Stream.of(
            "bun -e 'f(`a[${x}]`)'",
            "rg 'a[$(x)]'",
            "cat <<'EOF'\na[$(x)]\nEOF",
            "echo 'a[$(x)]'",
            "BODY=\"- [x] Fix \\`scan.ts\\`\"; gh pr create --title \"fix\" --body \"$BODY\"",
            "MSG='[feat] Fix `foo`'; git commit -m \"$MSG\"",
            "PATTERN='a[${b}]'; rg \"$PATTERN\"",
            "export REGEX='[0-9]+${foo}'",
            "cat <<< 'const a = arr[0]; const b = `${a}`'");
    }

    @ParameterizedTest(name = "scans subscript-shaped text outside shell sinks: {0}")
    @MethodSource("subscriptShaped")
    void scansSubscriptShapedTextOutsideShellSinks(String input) {
        expect(Scan.scan(input).kind()).toBe("scanned");
    }

    @ParameterizedTest(name = "keeps structurally uncertain Bash input opaque: {0}")
    @MethodSource("uncertain")
    void keepsStructurallyUncertainBashInputOpaque(String input) {
        expect(Scan.scan(input).kind()).toBe("opaque");
    }

    static Stream<String> uncertain() {
        return Stream.of("printf \"unterminated", "printf ok &&", "printf ok >", "echo > >out");
    }

    static Stream<Arguments> boundedTime() {
        return Stream.of(
            Arguments.of("repeated assignment value operators", "x[a]" + "=]".repeat(32_000)),
            Arguments.of("unclosed assignment subscripts", "a[\n".repeat(21_000)),
            Arguments.of("case patterns with substitutions", "case x in " + "[$(:)".repeat(10_000)),
            Arguments.of(
                "nested groups with bracket words",
                "{ ".repeat(31) + "echo " + "a[] ".repeat(15_000) + "; }".repeat(31)),
            Arguments.of("continued heredoc lines", "cat <<E\n" + "x\\\n".repeat(20_000) + "E\n"),
            Arguments.of("heredoc backslash runs", "cat <<E\n" + "\\".repeat(60_000) + "x\nE\n"));
    }

    @ParameterizedTest(name = "scans adversarial Bash input in bounded time: {0}")
    @MethodSource("boundedTime")
    void scansAdversarialBashInputInBoundedTime(String name, String input) {
        long start = System.nanoTime();
        Scan.scan(input);
        expect((System.nanoTime() - start) / 1e6).toBeLessThan(BUDGET_MS);
    }

    @Test
    @DisplayName("scans repeated zsh q flags in bounded time")
    void scansRepeatedZshQFlagsInBoundedTime() {
        long start = System.nanoTime();
        Scan.scan("echo ${(" + "q".repeat(40) + "!x}", "zsh");
        Scan.scan("echo ${(" + "q-".repeat(40) + "!x}", "zsh");
        expect((System.nanoTime() - start) / 1e6).toBeLessThan(BUDGET_MS);
    }

    static Stream<Arguments> powerShellPositions() {
        return Stream.of(
            Arguments.of("pwsh --command \"Remove-Item victim.txt\"", L("pwsh")),
            Arguments.of("Import-Module ./evil.psm1", L("Import-Module")),
            Arguments.of("Invoke-Expression 'Remove-Item victim.txt'", L("Invoke-Expression")),
            Arguments.of(". ./deploy.ps1", L("./deploy.ps1")),
            Arguments.of("& git status", L("git")),
            Arguments.of("& $Command status", L("$Command")),
            Arguments.of("Set-Location $HOME/$target; Get-ChildItem", L("Set-Location", "Get-ChildItem")),
            Arguments.of("Get-ChildItem | ForEach-Object { Remove-Item $_ }", L("Get-ChildItem", "ForEach-Object", "Remove-Item")),
            Arguments.of("Write-Output \"$(Get-ChildItem)\"", L("Write-Output", "Get-ChildItem")),
            Arguments.of("Remove-`Item victim", L("Remove-Item")),
            Arguments.of("Remove-Item`\r\n victim", L("Remove-Item\r", "victim")),
            Arguments.of("Invoke-`\nExpression 'Remove-Item victim'", L("Invoke-\nExpression")),
            Arguments.of("<# ignored #> Remove-Item victim", L("Remove-Item")),
            Arguments.of("[string]$x = Remove-Item victim", L("Remove-Item")));
    }

    @ParameterizedTest(name = "scans visible PowerShell command positions: {0}")
    @MethodSource("powerShellPositions")
    void scansVisiblePowerShellCommandPositions(String input, List<String> names) {
        Scan.Result result = Scan.scanPowerShell(input);
        expect(result.kind()).toBe("scanned");
        if (result instanceof Scan.Opaque) return;
        expect(heads(commands(result))).toEqual(names);
    }

    @ParameterizedTest(name = "reports incomplete PowerShell input: {0}")
    @MethodSource("incompletePowerShell")
    void reportsIncompletePowerShellInput(String input) {
        expect(Scan.scanPowerShell(input).kind()).toBe("opaque");
    }

    static Stream<String> incompletePowerShell() {
        return Stream.of("Write-Output \"unterminated", "Get-ChildItem |");
    }
}
