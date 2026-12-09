package opencode.core.shell;

import static effect4j.test.Expect.*;
import static opencode.core.shell.ScanTestSupport.*;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Port of packages/core/test/shell-scan/powershell-safety.test.ts (describe "PowerShell scanner safety"). */
@DisplayName("PowerShell scanner safety")
class PowershellSafetyTest {
    @Test
    @DisplayName("backticks in single quotes cannot hide subsequent executions")
    void backticksInSingleQuotesCannotHideSubsequentExecutions() {
        Scan.Result result = Scan.scanPowerShell("Write-Output '`'; Remove-Item victim; Write-Output '`'");
        expect(result.kind()).toBe("scanned");
        if (result instanceof Scan.Opaque) return;
        expect(words(commands(result)))
            .toEqual(L(L("Write-Output", "`"), L("Remove-Item", "victim"), L("Write-Output", "`")));
    }

    static Stream<String> escapedWhitespace() {
        return Stream.of(" ", "\t", "\u000b", "\f", " ", " ", " ", " ", "\n", "\r", "\r\n");
    }

    @ParameterizedTest(name = "recognizes comments after escaped whitespace at a token boundary {0}")
    @MethodSource("escapedWhitespace")
    void recognizesCommentsAfterEscapedWhitespaceAtATokenBoundary(String space) {
        expect(obj(Scan.scanPowerShell("Write-Output `" + space + "#'\nRemove-Item victim\n#'")))
            .toMatchObject(M(
                "kind", "scanned",
                "commands", L(M("words", L("Write-Output")), M("words", L("Remove-Item", "victim")))));
        for (String redirect : List.of("2>&1", "6>&1", "*>&1")) {
            expect(obj(Scan.scanPowerShell("% { Write-Output " + redirect + "`" + space + "#} '\nRemove-Item victim\n} #'")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(
                        M("words", L("%", any(String.class))),
                        M("words", L("Write-Output")),
                        M("words", L("Remove-Item", "victim")))));
        }
    }

    static Stream<String> backtickWhitespace() {
        return Stream.of(" ", "\t", "\u000b", "\f", " ", " ", " ", " ");
    }

    @ParameterizedTest(name = "keeps backtick whitespace inside strings literal: {0}")
    @MethodSource("backtickWhitespace")
    void keepsBacktickWhitespaceInsideStringsLiteral(String space) {
        Scan.Result result = Scan.scanPowerShell("% { Write-Output '`" + space + "#literal' \"`" + space + "#literal\" }");
        expect(result.kind()).toBe("scanned");
        if (result instanceof Scan.Opaque) return;
        expect(commands(result).get(1).words).toEqual(L("Write-Output", "`" + space + "#literal", space + "#literal"));
    }

    static Stream<String> embeddedGreaterThan() {
        return Stream.of("x2>&1", "x6>&1");
    }

    @ParameterizedTest(name = "keeps embedded greater-than text distinct from redirects: {0}")
    @MethodSource("embeddedGreaterThan")
    void keepsEmbeddedGreaterThanTextDistinctFromRedirects(String token) {
        expect(obj(Scan.scanPowerShell("Write-Output " + token + "#'\nRemove-Item victim\n#'")))
            .toMatchObject(M(
                "kind", "scanned",
                "commands", L(
                    M("resource", "Write-Output " + token.substring(0, 3), "words", L("Write-Output", token.substring(0, 3))),
                    M("words", L("Remove-Item", "victim")))));
    }

    static Stream<String> expressionModeComments() {
        return Stream.of(
            "1",
            ",1",
            "+1",
            "-1",
            ".1",
            "0x1",
            "0b1",
            "1L",
            "1kb",
            "1.0",
            "1+1",
            "1..2",
            "-not 1",
            "'x' -eq 1",
            "\"x\" -eq 1",
            "{} -eq 1");
    }

    @ParameterizedTest(name = "recognizes expression-mode comments without inventing command heads: {0}")
    @MethodSource("expressionModeComments")
    void recognizesExpressionModeCommentsWithoutInventingCommandHeads(String expression) {
        expect(obj(Scan.scanPowerShell(expression + "#'\nRemove-Item victim\n#'")))
            .toMatchObject(M("kind", "scanned", "commands", L(M("words", L("Remove-Item", "victim")))));
        expect(obj(Scan.scanPowerShell("% { " + expression + "#} '\nRemove-Item victim\n} #'")))
            .toMatchObject(M(
                "kind", "scanned",
                "commands", L(M("words", L("%", any(String.class))), M("words", L("Remove-Item", "victim")))));
    }

    static Stream<String> newlines() {
        return Stream.of("\n", "\r", "\r\n");
    }

    @ParameterizedTest(name = "ends nested block comments at {0}")
    @MethodSource("newlines")
    void endsNestedBlockCommentsAt(String newline) {
        Scan.Result result = Scan.scanPowerShell("ForEach-Object { # } ignored" + newline + "Remove-Item victim }");
        expect(result.kind()).toBe("scanned");
        if (result instanceof Scan.Opaque) return;
        expect(heads(commands(result))).toEqual(L("ForEach-Object", "Remove-Item"));
    }

    static Stream<String> blockDelimitersInStrings() {
        return Stream.of(
            "ForEach-Object { Write-Output \"it's } literal\"; Remove-Item victim }",
            "ForEach-Object { Write-Output \"a'b{c}\"; Remove-Item victim }",
            "ForEach-Object { Write-Output '`'; Remove-Item victim }",
            "ForEach-Object { Write-Output \"a`\"}b\"; Remove-Item victim }",
            "ForEach-Object { Write-Output \"a\"\"}b\"; Remove-Item victim }");
    }

    @ParameterizedTest(name = "keeps block delimiters inside strings: {0}")
    @MethodSource("blockDelimitersInStrings")
    void keepsBlockDelimitersInsideStrings(String input) {
        Scan.Result result = Scan.scanPowerShell(input);
        expect(result.kind()).toBe("scanned");
        if (result instanceof Scan.Opaque) return;
        expect(heads(commands(result))).toEqual(L("ForEach-Object", "Write-Output", "Remove-Item"));
    }

    @Test
    @DisplayName("preserves doubled double quotes in argument values")
    void preservesDoubledDoubleQuotesInArgumentValues() {
        Scan.Result result = Scan.scanPowerShell("Write-Output \"a\"\"b\"");
        expect(obj(result))
            .toMatchObject(M(
                "kind", "scanned",
                "commands", L(M("resource", "Write-Output \"a\"\"b\"", "words", L("Write-Output", "a\"b")))));
    }

    static Stream<String> completeLiteralTokens() {
        return Stream.of("'safe'", "\"safe\"", "{ Get-Item x }");
    }

    @ParameterizedTest(name = "recognizes comments after complete literal tokens: {0}")
    @MethodSource("completeLiteralTokens")
    void recognizesCommentsAfterCompleteLiteralTokens(String argument) {
        Scan.Result result = Scan.scanPowerShell("Write-Output " + argument + "# '\nRemove-Item victim\n# '");
        expect(result.kind()).toBe("scanned");
        if (result instanceof Scan.Opaque) return;
        expect(commands(result).stream().anyMatch(command -> "Remove-Item".equals(command.words.get(0)))).toBe(true);
        expect(commands(result).get(0).resource).toBe("Write-Output " + argument);
    }

    @Test
    @DisplayName("keeps generic-token quotes distinct from standalone strings")
    void keepsGenericTokenQuotesDistinctFromStandaloneStrings() {
        expect(obj(Scan.scanPowerShell("Write-Output pre'safe'#literal; Get-Item x")))
            .toMatchObject(M(
                "kind", "scanned",
                "commands", L(
                    M("resource", "Write-Output pre'safe'#literal", "words", L("Write-Output", "presafe#literal")),
                    M("resource", "Get-Item x", "words", L("Get-Item", "x")))));
        expect(obj(Scan.scanPowerShell("Write-Output 'safe'tail")))
            .toMatchObject(M(
                "kind", "scanned",
                "commands", L(M("resource", "Write-Output 'safe'tail", "words", L("Write-Output", "safe", "tail")))));
    }

    @Test
    @DisplayName("block matching agrees with tokenization after a merging redirect")
    void blockMatchingAgreesWithTokenizationAfterAMergingRedirect() {
        Scan.Result result = Scan.scanPowerShell("% { Get-Item x 2>&1# } '\nRemove-Item victim\n} # '");
        expect(result.kind()).toBe("scanned");
        if (result instanceof Scan.Opaque) return;
        expect(heads(commands(result))).toEqual(L("%", "Get-Item", "Remove-Item"));
    }

    static Stream<String> unsupportedLexicalModes() {
        return Stream.of(
            "cmd.exe \u0085--% \"ignored\nRemove-Item victim\n# \"",
            "Write-Output \u2018a'; Remove-Item victim; Write-Output 'b\u2019",
            "Write-Output \u201ca\"; Remove-Item victim; Write-Output \"b\u201d");
    }

    @ParameterizedTest(name = "refuses unsupported lexical modes: {0}")
    @MethodSource("unsupportedLexicalModes")
    void refusesUnsupportedLexicalModes(String input) {
        expect(Scan.scanPowerShell(input).kind()).toBe("opaque");
    }

    @ParameterizedTest(name = "ends stop-parsing at {0} even adjacent to completed tokens")
    @MethodSource("newlines")
    void endsStopParsingEvenAdjacentToCompletedTokens(String newline) {
        for (String argument : List.of("'x'", "\"x\"", "{}")) {
            Scan.Result result = Scan.scanPowerShell("Write-Output " + argument + "--% '" + newline + "Remove-Item victim" + newline + "# '");
            expect(obj(result))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(
                        M("words", L("Write-Output", any(String.class), "--%", "'")),
                        M("words", L("Remove-Item", "victim")))));
            Scan.Result block = Scan.scanPowerShell(
                "% { Write-Output " + argument + "--%} '" + newline + "Remove-Item victim" + newline + "} # '");
            expect(block.kind()).toBe("scanned");
            if (block instanceof Scan.Scanned s) expect(at(s.commands(), -1).words).toEqual(L("Remove-Item", "victim"));
        }
    }

    static Stream<String> malformedOrUnsupported() {
        return Stream.of(
            "& '' victim",
            "Write-Output ok > > out",
            "Write-Output ok > 2>&1",
            "Write-Output ok 2>&",
            "Write-Output ok 2>&2",
            "Write-Output ok 1>&1",
            "Write-Output ok >&1",
            "Write-Output ok 7> out",
            "Write-Output ok 2>>&1",
            "Write-Output ok > # missing target\nRemove-Item victim",
            "Write-Output ok | # missing pipeline\n",
            "| Remove-Item victim",
            "&& Remove-Item victim",
            "& & Remove-Item victim",
            "&",
            ".",
            "Write-Output ok; &",
            "Write-Output ok; .",
            "Set-Location \u2013StackName old",
            "Set-Location \u2014StackName old",
            "Set-Location \u2015StackName old");
    }

    @ParameterizedTest(name = "reports malformed or unsupported lexical syntax: {0}")
    @MethodSource("malformedOrUnsupported")
    void reportsMalformedOrUnsupportedLexicalSyntax(String input) {
        expect(Scan.scanPowerShell(input).kind()).toBe("opaque");
    }

    static Stream<String> directoryHeads() {
        return Stream.of(
            "Set-Location",
            "SL",
            "cd",
            "chdir",
            "Push-Location",
            "pushd",
            "Microsoft.PowerShell.Management\\sl");
    }

    @ParameterizedTest(name = "preserves commands with directory variables for Core policy through {0}")
    @MethodSource("directoryHeads")
    void preservesCommandsWithDirectoryVariablesForCorePolicy(String head) {
        expect(obj(Scan.scanPowerShell(head + " $target; Get-Item x")))
            .toMatchObject(M(
                "kind", "scanned",
                "commands", L(
                    M("resource", head + " $target", "words", L(head, "$target")),
                    M("resource", "Get-Item x", "words", L("Get-Item", "x")))));
        expect(Scan.scanPowerShell(head + " $HOME/project; Get-Item x").kind()).toBe("scanned");
    }

    static Stream<String> directoryCommandSyntax() {
        return Stream.of(
            "Pop-Location",
            "popd",
            "Microsoft.PowerShell.Management\\Pop-Location",
            "Set-Location -",
            "Set-Location +",
            "Set-Location -StackName old",
            "Set-Location -st old",
            "Set-Location -Path:C:relative",
            "Set-Location C:relative",
            "Set-Location Registry::HKEY_CURRENT_USER",
            "Set-Location $HOME/$target");
    }

    @ParameterizedTest(name = "preserves directory command syntax without deciding directory policy: {0}")
    @MethodSource("directoryCommandSyntax")
    void preservesDirectoryCommandSyntaxWithoutDecidingDirectoryPolicy(String input) {
        expect(obj(Scan.scanPowerShell(input + "; Get-Item x")))
            .toMatchObject(M(
                "kind", "scanned",
                "commands", L(
                    M("resource", input, "words", L((Object[]) input.split(" "))),
                    M("resource", "Get-Item x", "words", L("Get-Item", "x")))));
    }

    static Stream<String> aliases() {
        return Stream.of("%", "?", "foreach", "where", "iex");
    }

    @ParameterizedTest(name = "keeps command aliases visible: {0}")
    @MethodSource("aliases")
    void keepsCommandAliasesVisible(String head) {
        Scan.Result result = Scan.scanPowerShell("Get-Item x | " + head + " { Remove-Item victim }");
        expect(result.kind()).toBe("scanned");
        if (result instanceof Scan.Opaque) return;
        expect(heads(commands(result))).toEqual(L("Get-Item", head, "Remove-Item"));
    }

    static Stream<String> namesAndPaths() {
        return Stream.of(
            "Get-*",
            "./g?t",
            "./[gr]it",
            ".\\script.ps1",
            "..\\scripts\\run.ps1",
            "\\\\host\\share\\run.ps1");
    }

    @ParameterizedTest(name = "retains command names and paths without resolving them: {0}")
    @MethodSource("namesAndPaths")
    void retainsCommandNamesAndPathsWithoutResolvingThem(String head) {
        expect(obj(Scan.scanPowerShell("& " + head + " victim")))
            .toMatchObject(M(
                "kind", "scanned",
                "commands", L(M(
                    "resource", "& " + head + " victim",
                    "words", L(head, "victim"),
                    "rawWords", L(head, "victim")))));
    }

    @Test
    @DisplayName("recursively extracts commands from nested script blocks")
    void recursivelyExtractsCommandsFromNestedScriptBlocks() {
        Scan.Result result = Scan.scanPowerShell("Get-Item x | % { Get-Item y | ? { Remove-Item victim } }");
        expect(result.kind()).toBe("scanned");
        if (result instanceof Scan.Opaque) return;
        expect(heads(commands(result))).toEqual(L("Get-Item", "%", "Get-Item", "?", "Remove-Item"));
    }

    @Test
    @DisplayName("keeps hashes within words out of block-comment detection")
    void keepsHashesWithinWordsOutOfBlockCommentDetection() {
        Scan.Result result = Scan.scanPowerShell("% { Write-Output a#b }; Remove-Item victim");
        expect(result.kind()).toBe("scanned");
        if (result instanceof Scan.Opaque) return;
        expect(heads(commands(result))).toEqual(L("%", "Write-Output", "Remove-Item"));
    }

    static Stream<String> trailingSeparators() {
        return Stream.of(";", "&", "\n", "\r", "\r\n");
    }

    @ParameterizedTest(name = "never invents a command after a trailing {0}")
    @MethodSource("trailingSeparators")
    void neverInventsACommandAfterATrailing(String separator) {
        expect(obj(Scan.scanPowerShell("Get-Item x" + separator)))
            .toMatchObject(M(
                "kind", "scanned",
                "commands", L(M("resource", "Get-Item x", "words", L("Get-Item", "x")))));
    }

    static Stream<String> danglingPipelineTails() {
        return Stream.of("'victim'", "\"victim\"", "`victim", "{ Get-Item victim }");
    }

    @ParameterizedTest(name = "does not clear a dangling pipeline with a new empty statement: {0}")
    @MethodSource("danglingPipelineTails")
    void doesNotClearADanglingPipelineWithANewEmptyStatement(String tail) {
        expect(Scan.scanPowerShell("Get-Item x | ; Write-Output " + tail).kind()).toBe("opaque");
    }

    @Test
    @DisplayName("scans valid redirects without consuming command arguments")
    void scansValidRedirectsWithoutConsumingCommandArguments() {
        for (String redirect : List.of(">", ">>", "1>", "2>>", "3>", "4>", "5>", "6>", "*>", "*>>")) {
            expect(obj(Scan.scanPowerShell("Get-Item x " + redirect + " out.txt | Write-Output done")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(
                        M("resource", "Get-Item x " + redirect + " out.txt", "words", L("Get-Item", "x")),
                        M("resource", "Write-Output done", "words", L("Write-Output", "done")))));
        }
        for (String redirect : List.of("2>&1", "3>&1", "4>&1", "5>&1", "6>&1", "*>&1")) {
            expect(obj(Scan.scanPowerShell("Get-Item x " + redirect)))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(M("resource", "Get-Item x " + redirect, "words", L("Get-Item", "x")))));
        }
    }

    @Test
    @DisplayName("bounds script block nesting and input size")
    void boundsScriptBlockNestingAndInputSize() {
        expect(Scan.scanPowerShell("% { ".repeat(33) + "Get-Item x" + " }".repeat(33)).kind()).toBe("opaque");
        expect(Scan.scanPowerShell("Write-Output " + "x".repeat(64 * 1024)).kind()).toBe("opaque");
    }

    @Test
    @DisplayName("scans compound subexpressions with expression-mode comments inside expandable strings")
    void scansCompoundSubexpressionsWithExpressionModeCommentsInsideExpandableStrings() {
        Scan.Result result = Scan.scanPowerShell(
            "$x = \"$(switch ${x}#)\n{ default { Invoke-ProbeA; Set-Location /outside } })\"");
        expect(obj(result))
            .toMatchObject(M(
                "kind", "scanned",
                "commands", L(
                    M("resource", "Invoke-ProbeA", "words", L("Invoke-ProbeA")),
                    M("resource", "Set-Location /outside", "words", L("Set-Location", "/outside")))));
    }

    static Stream<String> blockCommentsAfterExpressionTokens() {
        return Stream.of(
            "${x}<# comment #>; Invoke-ProbeA; Set-Location /outside",
            "$(1)<# comment #>; Invoke-ProbeA; Set-Location /outside",
            "@(1)<# comment #>; Invoke-ProbeA; Set-Location /outside",
            "@{a=1}<# comment #>; Invoke-ProbeA; Set-Location /outside",
            "[int]<# comment #>$x = 1; Invoke-ProbeA; Set-Location /outside",
            "$x<# comment #>; Invoke-ProbeA; Set-Location /outside",
            "1<# comment #>; Invoke-ProbeA; Set-Location /outside");
    }

    @ParameterizedTest(name = "recognizes block comments immediately after expression tokens: {0}")
    @MethodSource("blockCommentsAfterExpressionTokens")
    void recognizesBlockCommentsImmediatelyAfterExpressionTokens(String source) {
        expect(obj(Scan.scanPowerShell(source)))
            .toMatchObject(M(
                "kind", "scanned",
                "commands", L(
                    M("resource", "Invoke-ProbeA", "words", L("Invoke-ProbeA")),
                    M("resource", "Set-Location /outside", "words", L("Set-Location", "/outside")))));
    }

    @Test
    @DisplayName("rejects mid-token here-string openers and preserves subsequent commands")
    void rejectsMidTokenHereStringOpenersAndPreservesSubsequentCommands() {
        expect(Scan.scanPowerShell("$x@'\n'; Invoke-ProbeA; Set-Location /outside; '\n'@").kind()).toBe("opaque");
        expect(obj(Scan.scanPowerShell("Write-Output $x@'\n'; Invoke-ProbeA; Set-Location /outside; #\n'@'")))
            .toMatchObject(M(
                "kind", "scanned",
                "commands", L(
                    M("words", L("Write-Output", "$x@\n")),
                    M("resource", "Invoke-ProbeA", "words", L("Invoke-ProbeA")),
                    M("resource", "Set-Location /outside", "words", L("Set-Location", "/outside")))));
    }

    static Stream<String> lexicalModeBoundaries() {
        return Stream.of(
            "Write-Output [a; Invoke-ProbeA; Set-Location /outside; Write-Output ]",
            "Write-Output \"${x\"'}\"#\"\nInvoke-ProbeA; Set-Location /outside\n# \"'",
            "Write-Output ${a`}'}; Invoke-ProbeA; Set-Location /outside; #'",
            ".'Write-Output'# '\nInvoke-ProbeA; Set-Location /outside\n# '",
            "$x > $null#'\n'; Invoke-ProbeA; Set-Location /outside; #'",
            "$x>$null#'\n'; Invoke-ProbeA; Set-Location /outside; #'",
            "Write-Output --% arg && Invoke-ProbeA; Set-Location /outside",
            "Write-Output > --% out.txt; Invoke-ProbeA; Set-Location /outside",
            "Write-Output `t#'\n'; Invoke-ProbeA; Set-Location /outside; #'",
            "[CmdletBinding()] param($x) Invoke-ProbeA; Set-Location /outside",
            "function f#a { Invoke-ProbeA; Set-Location /outside }; f#a",
            "\"$(\"a\"\"; Invoke-ProbeA; Set-Location /outside; \"b\"\")\"",
            "$x = \"$(\"a\"\"; Invoke-ProbeA; Set-Location /outside; \"b\"\")\"",
            "${a`u{0041}'}; Invoke-ProbeA; Set-Location /outside; #'",
            "\"${a`u{0041}\" # }; $(Invoke-ProbeA); $(Set-Location /outside)\"",
            "@\"\n${a`u{0041}\n\"@; ' # } $(Invoke-ProbeA); $(Set-Location /outside)\n\"@#'",
            "$probe[-$(Invoke-ProbeA)]; $probe[1+$(Set-Location /outside)]",
            "function else {}\nelse\nInvoke-ProbeA\nSet-Location /outside\n{}",
            "function catch {}\ncatch\nInvoke-ProbeA\nSet-Location /outside\n{}",
            "switch ('x') {\n  a#'\n  ' {} default { Invoke-ProbeA; Set-Location /outside } # '\n}",
            "data -SupportedCommand a<#'#> ' {}; Invoke-ProbeA; Set-Location /outside # ' {}",
            "if ($false) { switch -File $global:probe[0#'\n] { default {} } }; Invoke-ProbeA; Set-Location /outside # ' {} }",
            "if ($false) { switch -File $.a[a<#'#>'] { default {} } }; Invoke-ProbeA; Set-Location /outside # '] {} }",
            "Write-Output 'a'b[a<#'#>']; Invoke-ProbeA; Set-Location /outside; # ']",
            "try { throw 1 } catch [Exception<#'#>] { Invoke-ProbeA; Set-Location /outside } # ' {}",
            "Write-Output --`%('| Invoke-ProbeA; Set-Location /outside #')",
            "if ($false) { Set-Location --`%('\n} if ($true) { Invoke-ProbeA; Set-Location /outside # ')\n}",
            "if ($false) { $.a<#'#>' }; Invoke-ProbeA; Set-Location /outside; #' }",
            "-$n#'\nInvoke-ProbeA; Set-Location /outside\n#'",
            "--$n<#'#>; Invoke-ProbeA; Set-Location /outside; #'",
            "Invoke-ProbeA \"$( \"a`\"; Invoke-ProbeB; Set-Location /outside; `\"b\" )\"",
            "Invoke-ProbeA \"$( `\"'\"; Invoke-ProbeB; Set-Location /outside; \"'`\" )\"",
            "Invoke-ProbeA \"$( \"a`\"\"\"\"; Invoke-ProbeB; Set-Location /outside; \"c`\"\"\"\" )\"",
            "Invoke-ProbeA \"$( \"\"$( \"\"\"\"'\"\"\"\"; Invoke-ProbeB; Set-Location /outside; \"\"\"\"'\"\"\"\" )\"\" )\"",
            "Invoke-ProbeA \"$( Invoke-ProbeA @\"\n\"\"@; Invoke-ProbeB; Set-Location /outside; '\n\"@#'\n)\"",
            "Invoke-ProbeA \"$( '(' )\"#\" )\"; Invoke-ProbeB; Set-Location /outside",
            "Invoke-ProbeA \"$( <# ( #> )\"#\" )\"; Invoke-ProbeB; Set-Location /outside",
            "Invoke-ProbeA \"$( # (\n)\"#\" )\"; Invoke-ProbeB; Set-Location /outside",
            "Invoke-ProbeA \"$( ${(} )\"#\" )\"; Invoke-ProbeB; Set-Location /outside",
            "Invoke-ProbeA \"$( \"(\" )\"#\" )\"; Invoke-ProbeB; Set-Location /outside",
            "@\"\n$( '(' )\n\"@ ' )\n\"@\nInvoke-ProbeA; Set-Location /outside\n#'",
            "Write-Output arg`\r\nInvoke-ProbeA\r\nSet-Location /outside",
            "Write-Output arg`\r\n#'\r\nInvoke-ProbeA; Set-Location /outside\r\n#'",
            "@\"\n`\r\n\"@; Invoke-ProbeA; Set-Location /outside; '\r\n\"@#'",
            "switch ('x') {\n  $a#'\n  ' {} default { Invoke-ProbeA; Set-Location /outside } # '\n}",
            "switch ('x') {\n  1#'\n  ' {} default { Invoke-ProbeA; Set-Location /outside } # '\n}",
            "switch ('x') {\n  ${a}b#'\n  ' {} default { Invoke-ProbeA; Set-Location /outside } # '\n}",
            "switch ('x') {\n  $a<#'#>' {} default { Invoke-ProbeA; Set-Location /outside } # '\n}",
            "if ($false) { switch -File @{} { a {} --% {} } }; Invoke-ProbeA; Set-Location /outside <#\n} } #>",
            "- 1#'\nInvoke-ProbeA; Set-Location /outside\n#'",
            "- $n#'\nInvoke-ProbeA; Set-Location /outside\n#'",
            "-- $n#'\nInvoke-ProbeA; Set-Location /outside\n#'",
            "-[int]$n#'\nInvoke-ProbeA; Set-Location /outside\n#'",
            "--[int]$n#'\nInvoke-ProbeA; Set-Location /outside\n#'",
            "$:a = Invoke-ProbeA; $:b = Set-Location /outside",
            "$α = Invoke-ProbeA; $β = Set-Location /outside",
            "foreach ($:a in Set-Location /outside) { Invoke-ProbeA }",
            "foreach ($α in Set-Location /outside) { Invoke-ProbeA }",
            "$:a#'\nInvoke-ProbeA; Set-Location /outside\n#'",
            "$α#'\nInvoke-ProbeA; Set-Location /outside\n#'",
            "$:a = @(1); Write-Output $:a[0]#'\nInvoke-ProbeA; Set-Location /outside\n#'",
            "$α = @(1); Write-Output $α[0]#'\nInvoke-ProbeA; Set-Location /outside\n#'",
            "Write-Output $?[a<#'#>']; Invoke-ProbeA; Set-Location /outside; # ']",
            "Write-Output $?a[a<#'#>']; Invoke-ProbeA; Set-Location /outside; # ']",
            "Write-Output $?.a[a<#'#>']; Invoke-ProbeA; Set-Location /outside; # ']",
            "Write-Output ${a}::b[a<#'#>']; Invoke-ProbeA; Set-Location /outside; # ']",
            "Write-Output $a..b[a<#'#>']; Invoke-ProbeA; Set-Location /outside; # ']",
            "function f ([a#]$x) {}; Invoke-ProbeA; Set-Location /outside <#\n]) {} #>",
            "if ($false) { [a#]$x }; Invoke-ProbeA; Set-Location /outside <#\n] } #>",
            "if ($false) { $x.Foo[a#]() }; Invoke-ProbeA; Set-Location /outside <#\n] } #>",
            "try { } catch [a#] { Invoke-ProbeA; Set-Location /outside } <#\n] {} #>",
            "Write-Output a,#'\nb; Invoke-ProbeA; Set-Location /outside; #'",
            "Write-Output a,<#'#>b; Invoke-ProbeA; Set-Location /outside; #'",
            "Write-Output a,@'\n'\n'@; Invoke-ProbeA; Set-Location /outside; #'",
            "Write-Output a,@{k=1#'\n}; Invoke-ProbeA; Set-Location /outside; #'}",
            "Write-Output a,$probe[0]#'\nInvoke-ProbeA; Set-Location /outside\n#'",
            "Invoke-ProbeA \"$( \"a``\"\"; Invoke-ProbeB; Set-Location /outside; `\"c``\"\" )\"",
            "Invoke-ProbeA \"$( \"a``\"\"; Invoke-ProbeB; Set-Location /outside; \"\"c``\"\" )\"",
            "Invoke-ProbeA \"$( `\"a``\"\"; Invoke-ProbeB; Set-Location /outside; `\"c``\"\" )\"",
            "Invoke-ProbeA \"$( Write-Output ``\"a; Invoke-ProbeB; Set-Location /outside; Write-Output ``\" )\"",
            "Invoke-ProbeA \"$( Invoke-ProbeA --% \"\"`\" && Set-Location /outside\n)\"",
            "Write-Output a, --% ; Invoke-ProbeA; Set-Location /outside",
            "Write-Output a,\n--% ; Invoke-ProbeA; Set-Location /outside",
            "Write-Output a, --`% ; Invoke-ProbeA; Set-Location /outside",
            "Write-Output a,<##>--% ; Invoke-ProbeA; Set-Location /outside",
            "Write-Output -Param: --% ; Invoke-ProbeA; Set-Location /outside",
            "Write-Output -Param:<##>--% ; Invoke-ProbeA; Set-Location /outside",
            "Write-Output a,`\r\n1# ; Invoke-ProbeA; Set-Location /outside",
            "Write-Output a,`\r\n$x# ; Invoke-ProbeA; Set-Location /outside",
            "Write-Output a,`\n\n1# ; Invoke-ProbeA; Set-Location /outside",
            "Write-Output a,` #'\nb; Invoke-ProbeA; Set-Location /outside\n#'",
            "Write-Output a,` <#'#>b; Invoke-ProbeA; Set-Location /outside; #'",
            "Write-Output a,` @'\n'\n'@; Invoke-ProbeA; Set-Location /outside; #'",
            "Write-Output a,` @{k=1#'\n}; Invoke-ProbeA; Set-Location /outside; #'}",
            "Write-Output x,'a'[0]#'\nInvoke-ProbeA; Set-Location /outside\n#'",
            "Write-Output x,\"a\"[0]#'\nInvoke-ProbeA; Set-Location /outside\n#'",
            "Write-Output x,'a'#'\nInvoke-ProbeA; Set-Location /outside\n#'",
            "Write-Output x,'a'<#'#>; Invoke-ProbeA; Set-Location /outside; #'",
            "Write-Output $probe.Length#'\nInvoke-ProbeA; Set-Location /outside\n#'",
            "Write-Output $probe.Length<#'#>; Invoke-ProbeA; Set-Location /outside; #'",
            "Write-Output $probe.<#'#>Length; Invoke-ProbeA; Set-Location /outside; #'",
            "Write-Output $probe.#'\nLength; Invoke-ProbeA; Set-Location /outside\n#'",
            "Write-Output (1).ToString#'\nInvoke-ProbeA; Set-Location /outside\n#'",
            "Write-Output (1)?.ToString#'\nInvoke-ProbeA; Set-Location /outside\n#'",
            "Write-Output 'a'.Length#'\nInvoke-ProbeA; Set-Location /outside\n#'",
            "Write-Output ${probe}.Length#'\nInvoke-ProbeA; Set-Location /outside\n#'",
            "Write-Output x,$probe.Length#'\nInvoke-ProbeA; Set-Location /outside\n#'",
            "Write-Output x,${probe}.Length#'\nInvoke-ProbeA; Set-Location /outside\n#'");
    }

    @ParameterizedTest(name = "does not hide commands across lexical mode boundaries: {0}")
    @MethodSource("lexicalModeBoundaries")
    void doesNotHideCommandsAcrossLexicalModeBoundaries(String source) {
        Scan.Result result = Scan.scanPowerShell(source);
        expect(result.kind()).toBe("scanned");
        if (result instanceof Scan.Opaque) return;
        expect(heads(commands(result))).toContain("Invoke-ProbeA");
        expect(words(commands(result))).toContainEqual(L("Set-Location", "/outside"));
    }
}
