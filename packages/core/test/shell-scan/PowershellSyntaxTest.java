package opencode.core.shell;

import static effect4j.test.Expect.*;
import static opencode.core.shell.ScanTestSupport.*;

import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Port of packages/core/test/shell-scan/powershell-syntax.test.ts (describe "PowerShell practical syntax"). */
@DisplayName("PowerShell practical syntax")
class PowershellSyntaxTest {
    static Stream<Arguments> resourceCases() {
        return Stream.of(
            Arguments.of("$result = git status", L("git status")),
            Arguments.of("$result += (git status)", L("git status")),
            Arguments.of("[string]$result = git status", L("git status")),
            Arguments.of("$x = 1; $x++; git status", L("git status")),
            Arguments.of("$true; 1 + 2; 'literal'; git status", L("git status")),
            Arguments.of("${result}# ignored\ngit status", L("git status")),
            Arguments.of("Write-Output { ${result}# ignored\ngit status }", L("Write-Output { ${result}# ignored\ngit status }", "git status")),
            Arguments.of("Switch-Branch main; Function-Name arg", L("Switch-Branch main", "Function-Name arg")),
            Arguments.of("(git status)", L("git status")),
            Arguments.of("@(git status; git diff)", L("git status", "git diff")),
            Arguments.of("$x = @{ status = git status; count = 1 }", L("git status")),
            Arguments.of("if (Test-Path file) { git status } else { git diff }", L("Test-Path file", "git status", "git diff")),
            Arguments.of("if ($true) { git status } elseif ($false) { git diff }", L("git status", "git diff")),
            Arguments.of("foreach ($file in (Get-ChildItem .)) { Get-Content $file }", L("Get-ChildItem .", "Get-Content $file")),
            Arguments.of("foreach ($file in Get-ChildItem .) { Get-Content $file }", L("Get-ChildItem .", "Get-Content $file")),
            Arguments.of("for ($i = 0; $i -lt 2; $i++) { git status }", L("git status")),
            Arguments.of("while (Test-Path file) { git status; break }", L("Test-Path file", "git status")),
            Arguments.of("do { git status } until ($true)", L("git status")),
            Arguments.of("function Get-Status { param($file); git status }; Get-Status", L("git status", "Get-Status")),
            Arguments.of("function Get-Status($file = (Get-Item .)) { git status }", L("Get-Item .", "git status")),
            Arguments.of("try { git status } catch { Write-Output $_ } finally { git diff }", L("git status", "Write-Output $_", "git diff")),
            Arguments.of("& { git status }", L("& { git status }", "git status")),
            Arguments.of("return git status", L("git status")),
            Arguments.of("<# <# ignored } #> #> ignored\ngit status", L("git status")),
            Arguments.of("git <# ignored #> status", L("git <# ignored #> status")),
            Arguments.of("Write-Output \"$(git status)\"", L("Write-Output \"$(git status)\"", "git status")),
            Arguments.of("Write-Output \"$(Write-Output \"$(git status)\")\"", L("Write-Output \"$(Write-Output \"$(git status)\")\"", "Write-Output \"$(git status)\"", "git status")),
            Arguments.of("Write-Output @'\n$(not-a-command)\n'@; git status", L("Write-Output @'\n$(not-a-command)\n'@", "git status")),
            Arguments.of("Write-Output @\"\n$(git status)\n\"@", L("Write-Output @\"\n$(git status)\n\"@", "git status")),
            Arguments.of("cmd.exe --% $(literal) > literal.txt; still-literal\ngit status", L("cmd.exe --% $(literal) > literal.txt; still-literal", "git status")),
            Arguments.of("cmd.exe --% \"literal|still-literal\" | Write-Output done", L("cmd.exe --% \"literal|still-literal\"", "Write-Output done")),
            Arguments.of("Write-Output '--%' ; git status", L("Write-Output '--%'", "git status")),
            Arguments.of("Write-Output prefix--% literal; git status", L("Write-Output prefix--% literal", "git status")),
            Arguments.of("git status |\n\n# comment\nOut-String", L("git status", "Out-String")),
            Arguments.of("ssh user@'host'", L("ssh user@'host'")),
            Arguments.of("git clone git@'github.com':org/repo", L("git clone git@'github.com':org/repo")),
            Arguments.of("switch ($x) { default { git status } }", L("git status")),
            Arguments.of("switch ('a#b') { a#b { git status } }", L("git status")),
            Arguments.of("[Parameter(Mandatory=$true)] param([string]$x = (git status)) git diff", L("git status", "git diff")),
            Arguments.of("@\"\n$(Write-Output '\n\"@'; git status)\n\"@", L("Write-Output '\n\"@'", "git status")),
            Arguments.of("class C { [int]$x = (git status); [void] M() { git diff } }", L("git status", "git diff")),
            Arguments.of("enum Color { Red; Green = 2 }; git status", L("git status")),
            Arguments.of("[IO.File]::Delete('C:\\victim')", L("[IO.File]::Delete('C:\\victim')")),
            Arguments.of("[scriptblock]::Create(\"Remove-Item victim\").Invoke()", L("[scriptblock]::Create(\"Remove-Item victim\")", "[scriptblock]::Create(\"Remove-Item victim\").Invoke()")),
            Arguments.of("([scriptblock]::Create(\"Remove-Item victim\")).Invoke()", L("[scriptblock]::Create(\"Remove-Item victim\")", "([scriptblock]::Create(\"Remove-Item victim\")).Invoke()")),
            Arguments.of("$ExecutionContext.InvokeCommand.InvokeScript(\"Remove-Item victim\")", L("$ExecutionContext.InvokeCommand.InvokeScript(\"Remove-Item victim\")")),
            Arguments.of("Write-Output $proc.Kill()", L("Write-Output $proc.Kill()", "$proc.Kill()")),
            Arguments.of("$proc.'Kill'(); $proc.('Ki' + 'll')(); $proc?.Dispose()", L("$proc.'Kill'()", "$proc.('Ki' + 'll')()", "$proc?.Dispose()")),
            Arguments.of("[IO.File]::De`lete('x'); [IO.File]:: Delete('y'); $proc.\nKill()", L("[IO.File]::De`lete('x')", "[IO.File]:: Delete('y')", "$proc.\nKill()")),
            Arguments.of("\"payload\" >> ~/.bashrc; (git status) > out.txt", L("\"payload\" >> ~/.bashrc", "(git status) > out.txt", "git status")));
    }

    @ParameterizedTest(name = "extracts command resources from {0}")
    @MethodSource("resourceCases")
    void extractsCommandResources(String source, List<String> resources) {
        Scan.Result result = Scan.scanPowerShell(source);
        expect(result.kind()).toBe("scanned");
        if (result instanceof Scan.Opaque) return;
        expect(resources(commands(result))).toEqual(resources);
    }

    static Stream<String> newlines() {
        return Stream.of("\n", "\r", "\r\n");
    }

    @ParameterizedTest(name = "distinguishes standalone continuations from escapes inside tokens: {0}")
    @MethodSource("newlines")
    void distinguishesStandaloneContinuationsFromEscapesInsideTokens(String newline) {
        expect(obj(Scan.scanPowerShell("git `" + newline + "\tstatus")))
            .toMatchObject(M(
                "kind", "scanned",
                "commands", L(M("words", L("git", "status"), "rawWords", L("git", "status")))));
        expect(obj(Scan.scanPowerShell("Write-Output left`" + newline + "right")))
            .toMatchObject(M(
                "kind", "scanned",
                "commands", newline.equals("\r\n")
                    ? L(
                        M("words", L("Write-Output", "left\r"), "rawWords", L("Write-Output", "left`\r")),
                        M("words", L("right"), "rawWords", L("right")))
                    : L(M(
                        "words", L("Write-Output", "left" + newline + "right"),
                        "rawWords", L("Write-Output", "left`" + newline + "right")))));
    }

    @Test
    @DisplayName("decodes literal backtick escapes without evaluating expressions")
    void decodesLiteralBacktickEscapesWithoutEvaluatingExpressions() {
        String source = "& \"Wr`ite-Output\" \"tab`tnewline`n`u{1f642}\" left`;right";
        expect(obj(Scan.scanPowerShell(source)))
            .toMatchObject(M(
                "kind", "scanned",
                "commands", L(M(
                    "resource", source,
                    "words", L("Write-Output", "tab\tnewline\n🙂", "left;right"),
                    "rawWords", L("\"Wr`ite-Output\"", "\"tab`tnewline`n`u{1f642}\"", "left`;right")))));
    }

    @Test
    @DisplayName("preserves word offsets relative to each raw command, including nested invocations")
    void preservesWordOffsetsRelativeToEachRawCommandIncludingNestedInvocations() {
        String source = "  & git\tstatus\t--short; Write-Output \"$(git\tlog)\"";
        Scan.Result result = Scan.scanPowerShell(source);
        expect(result.kind()).toBe("scanned");
        if (result instanceof Scan.Opaque) return;
        List<Scan.Command> commands = commands(result);
        expect(commands.get(0).wordEnds).toEqual(L(5, 12, 20));
        expect(commands.get(2).resource).toBe("git\tlog");
        for (Scan.Command command : commands) {
            expect(command.wordEnds).toHaveLength(command.rawWords.size());
            for (int index = 0; index < command.rawWords.size(); index++) {
                String word = command.rawWords.get(index);
                int end = command.wordEnds.get(index);
                expect(command.resource.substring(end - word.length(), end)).toBe(word);
            }
        }
    }

    static Stream<Arguments> statementHeadCases() {
        return Stream.of(
            Arguments.of("ForEach-Object { git status }", true),
            Arguments.of("git status; ForEach-Object { git diff }", true),
            Arguments.of("git status | ForEach-Object { git diff }", null),
            Arguments.of("git status && ForEach-Object { git diff }", null),
            Arguments.of("git status || ForEach-Object { git diff }", null),
            Arguments.of("& ForEach-Object { git status }", null),
            Arguments.of("& 'ForEach-Object' { git status }", null),
            Arguments.of("% { git status }", true),
            Arguments.of("foreachthing { git status }", true));
    }

    @ParameterizedTest(name = "retains caller and lexical statement-head context: {0}")
    @MethodSource("statementHeadCases")
    void retainsCallerAndLexicalStatementHeadContext(String source, Boolean statementHead) {
        Scan.Result result = Scan.scanPowerShell(source);
        expect(result.kind()).toBe("scanned");
        if (result instanceof Scan.Opaque) return;
        List<Scan.Command> commands = commands(result);
        Scan.Command caller = commands.stream()
            .filter(command -> command.rawWords.get(command.rawWords.size() - 1).startsWith("{"))
            .findFirst()
            .orElse(null);
        expect(caller).toBeDefined();
        expect(caller.statementHead ? Boolean.TRUE : null).toBe(statementHead);
        expect(at(commands, -1).words.get(0)).toBe("git");
    }

    static Stream<String> incomplete() {
        return Stream.of(
            "if ($true) { git status",
            "Write-Output \"$(git status\"",
            "Write-Output @(git status",
            "Write-Output @'\nunclosed",
            "<# unclosed",
            "git status |\n# no operand",
            "Write-Output `u{110000}",
            "Write-Output `u{xyz}");
    }

    @ParameterizedTest(name = "bounds and reports incomplete lexical structures: {0}")
    @MethodSource("incomplete")
    void boundsAndReportsIncompleteLexicalStructures(String source) {
        expect(Scan.scanPowerShell(source).kind()).toBe("opaque");
    }

    @Test
    @DisplayName("bounds mixed expression, string, and block recursion")
    void boundsMixedExpressionStringAndBlockRecursion() {
        expect(Scan.scanPowerShell("$(".repeat(40) + "git status" + ")".repeat(40)).kind()).toBe("opaque");
        expect(Scan.scanPowerShell("Write-Output \"$(".repeat(40) + "git status" + ")\"".repeat(40)).kind()).toBe("opaque");
    }
}
