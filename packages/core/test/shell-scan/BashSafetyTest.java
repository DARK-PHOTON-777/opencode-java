package opencode.core.shell;

import static effect4j.test.Expect.*;
import static opencode.core.shell.ScanTestSupport.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Port of packages/core/test/shell-scan/bash-safety.test.ts. */
class BashSafetyTest {
    static final List<String[]> executions = List.of(
        new String[] {"printf safe; \"scan_probe\"", "scan_probe"},
        new String[] {"printf safe; 'scan_probe'", "scan_probe"},
        new String[] {"printf safe; $(printf scan_probe)", "$(printf scan_probe)"},
        new String[] {"X=${unset:-a b} scan_probe", "scan_probe"},
        new String[] {"X=value # comment\nscan_probe", "scan_probe"},
        new String[] {"printf \"%s\" `\\$(scan_probe)`", "scan_probe"},
        new String[] {"printf %s `printf \\\\\"; scan_probe; printf \\\\\"`", "scan_probe"},
        new String[] {"if true; then X=x scan_probe; fi", "scan_probe"},
        new String[] {"if true; then >/dev/null X=x scan_probe; fi", "scan_probe"},
        new String[] {"printf safe; { scan_probe; }", "scan_probe"},
        new String[] {"if true; then { scan_probe; }; fi", "scan_probe"},
        new String[] {"s{can_probe,can_probe}", "s{can_probe,can_probe}"},
        new String[] {"printf safe; # comment\n\"scan_probe\"", "scan_probe"},
        new String[] {"printf safe; \\\n'scan_probe'", "scan_probe"});

    @Nested
    @DisplayName("Bash execution safety")
    class ExecutionSafety {
        static Stream<Arguments> commandSyntaxVisible() {
            List<Arguments> out = new ArrayList<>();
            for (String shell : List.of("bash", "zsh"))
                for (String[] e : executions) out.add(Arguments.of(shell, e[0], e[1]));
            return out.stream();
        }

        @ParameterizedTest(name = "{0} command syntax is visible: {1}")
        @MethodSource("commandSyntaxVisible")
        void commandSyntaxIsVisible(String shell, String source, String head) {
            String executable = which(shell);
            Assumptions.assumeTrue(executable != null, shell + " not installed");
            Exec execution = spawnSync(shellCommand(shell, executable, "scan_probe() { printf 'executed\\n' >&2; }; " + source));
            expect(execution.stderr()).toContain("executed\n");
            Scan.Result result = Scan.scan(source);
            expect(result.kind()).toBe("scanned");
            if (result instanceof Scan.Opaque o) throw new IllegalStateException(o.reason());
            expect(heads(commands(result))).toContain(head);
        }

        static Stream<String> malformedCommandPositions() {
            return Stream.of(
                "printf ok && # comment",
            "\"if\" true; then printf safe; fi",
            "X=x if true; then printf safe; fi",
            "(printf ok) &&",
            "{ printf ok; } ||",
            "(printf ok) |",
            "(printf ok) |&");
        }

        @ParameterizedTest(name = "rejects malformed command positions: {0}")
        @MethodSource("malformedCommandPositions")
        void rejectsMalformedCommandPositions(String source) {
            expect(Scan.scan(source).kind()).toBe("opaque");
        }

        @ParameterizedTest(name = "recognizes shell whitespace {0}")
        @MethodSource("shellWhitespace")
        void recognizesShellWhitespace(String space) {
            expect(obj(Scan.scan("printf" + space + "ok")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(M("resource", "printf" + space + "ok", "words", L("printf", "ok")))));
        }

        static Stream<String> shellWhitespace() {
            return Stream.of(" ", "\t");
        }

        static Stream<String> nonShellWhitespace() {
            return Stream.of("\r", "\u000b", "\f", " ", "﻿");
        }

        @ParameterizedTest(name = "does not normalize non-shell whitespace {0}")
        @MethodSource("nonShellWhitespace")
        void doesNotNormalizeNonShellWhitespace(String space) {
            expect(Scan.scan(space + "printf ok").kind()).toBe("opaque");
            expect(Scan.scan("printf" + space + "ok").kind()).toBe("opaque");
        }

        static Stream<String> quotedCommandNames() {
            return Stream.of("'123'", "\"123\"", "1\\23");
        }

        @ParameterizedTest(name = "does not consume quoted command names as fd prefixes: {0}")
        @MethodSource("quotedCommandNames")
        void doesNotConsumeQuotedCommandNamesAsFdPrefixes(String head) {
            expect(obj(Scan.scan(head + ">/dev/null argument")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(M("resource", head + ">/dev/null argument", "words", L("123", "argument")))));
        }

        static Stream<String> unsupportedGroupPositions() {
            return Stream.of(
                "'' > output",
            "''",
            "> output (printf ok)",
            "(printf ok) >output pwd",
            "{ printf ok; } >output X=x",
            "(printf ok) &>output pwd");
        }

        @ParameterizedTest(name = "keeps unsupported group positions and empty command names opaque: {0}")
        @MethodSource("unsupportedGroupPositions")
        void keepsUnsupportedGroupPositionsAndEmptyCommandNamesOpaque(String source) {
            expect(Scan.scan(source).kind()).toBe("opaque");
        }

        static Stream<Arguments> commandlessRedirects() {
            return Stream.of(
                Arguments.of("X=value > /dev/null", "X=value > /dev/null", "X=value >"),
            Arguments.of("X=x 2> output", "X=x 2> output", "X=x 2>"),
            Arguments.of("X=x < input", "X=x < input", "X=x <"),
            Arguments.of("> /dev/null", "> /dev/null", ">"),
            Arguments.of("2>> output", "2>> output", "2>>"),
            Arguments.of(">output 2>&1", ">output 2>&1", ">output"));
        }

        @ParameterizedTest(name = "retains commandless redirects as explicit permission resources: {0}")
        @MethodSource("commandlessRedirects")
        void retainsCommandlessRedirectsAsExplicitPermissionResources(String source, String resource, String head) {
            expect(obj(Scan.scan(source)))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(M("resource", resource, "words", L(head), "rawWords", L(head)))));
        }

        static Stream<String> redirectTargets() {
            return Stream.of(
                ">",
            "X=x >",
            "X=x > # comment\nprintf ok",
            ">; printf ok",
            "(printf ok) >",
            "{ printf ok; } >");
        }

        @ParameterizedTest(name = "still requires redirect targets: {0}")
        @MethodSource("redirectTargets")
        void stillRequiresRedirectTargets(String source) {
            expect(obj(Scan.scan(source))).toEqual(M("kind", "opaque", "reason", "invalid-redirect"));
        }

        static Stream<Arguments> groupRedirects() {
            return Stream.of(
                Arguments.of("{ printf ok; } > output", "> output", ">"),
            Arguments.of("{ printf ok; } 2> output", "2> output", "2>"),
            Arguments.of("{ printf ok; } &> output", "&> output", "&>"),
            Arguments.of("(printf ok) > output", "> output", ">"),
            Arguments.of("{ printf ok; }; X=x > output", "X=x > output", "X=x >"));
        }

        @ParameterizedTest(name = "retains file redirects on compound groups and trailing assignments: {0}")
        @MethodSource("groupRedirects")
        void retainsFileRedirectsOnCompoundGroupsAndTrailingAssignments(String source, String redirectResource, String head) {
            expect(obj(Scan.scan(source)))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(
                        M("resource", "printf ok", "words", L("printf", "ok"), "rawWords", L("printf", "ok")),
                        M("resource", redirectResource, "words", L(head), "rawWords", L(head)))));
        }

        static Stream<String> descriptorDuplications() {
            return Stream.of(
                "{ printf ok; } 2>&1",
            "(printf ok) 2>&1",
            "(printf ok) 2>&-");
        }

        @ParameterizedTest(name = "does not invent redirect commands for pure group descriptor duplications: {0}")
        @MethodSource("descriptorDuplications")
        void doesNotInventRedirectCommandsForPureGroupDescriptorDuplications(String source) {
            expect(obj(Scan.scan(source)))
                .toEqual(M(
                    "kind", "scanned",
                    "commands", L(M("resource", "printf ok", "words", L("printf", "ok"), "rawWords", L("printf", "ok")))));
        }

        static Stream<String> commandlessSubstitutions() {
            return Stream.of(
                "X=x >$(printf output)",
            ">$(printf output)",
            "{ :; } >$(printf output)",
            "(:) >$(printf output)");
        }

        @ParameterizedTest(name = "retains both redirect resources and explicit substitutions in commandless redirects: {0}")
        @MethodSource("commandlessSubstitutions")
        void retainsBothRedirectResourcesAndExplicitSubstitutionsInCommandlessRedirects(String source) {
            Scan.Result result = Scan.scan(source);
            expect(result.kind()).toBe("scanned");
            if (result instanceof Scan.Opaque) return;
            String redirectHead = source.startsWith("X=x") ? "X=x >$(printf output)" : ">$(printf output)";
            expect(heads(commands(result)))
                .toEqual(source.contains(":") ? L(":", redirectHead, "printf") : L(redirectHead, "printf"));
            expect(at(commands(result), -1).toMap())
                .toEqual(M("resource", "printf output", "words", L("printf", "output"), "rawWords", L("printf", "output")));
        }

        @Test
        @DisplayName("scans a list following a group redirect suffix")
        void scansAListFollowingAGroupRedirectSuffix() {
            expect(obj(Scan.scan("(printf ok) >output && pwd")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(
                        M("resource", "printf ok", "words", L("printf", "ok"), "rawWords", L("printf", "ok")),
                        M("resource", ">output", "words", L(">output"), "rawWords", L(">output")),
                        M("resource", "pwd", "words", L("pwd"), "rawWords", L("pwd")))));
        }

        @Test
        @DisplayName("retains explicit colon commands and their redirects after a group")
        void retainsExplicitColonCommandsAndTheirRedirectsAfterAGroup() {
            expect(obj(Scan.scan("(printf ok); : > output")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(
                        M("resource", "printf ok", "words", L("printf", "ok")),
                        M("resource", ": > output", "words", L(":")))));
        }

        @Test
        @DisplayName("does not repeatedly rescan nested conditionals")
        void doesNotRepeatedlyRescanNestedConditionals() {
            String source = "printf " + "x".repeat(1024);
            for (int i = 0; i < 16; i++) source = "if true; then echo $(" + source + "); fi";
            expect(Scan.scan(source).kind()).toBe("scanned");
            expect(obj(Scan.scan("if true; then echo $(printf safe); fi")))
                .toMatchObject(M(
                    "kind", "scanned",
                    "commands", L(
                        M("resource", "true", "words", L("true")),
                        M("resource", "echo $(printf safe)", "words", L("echo", "$(printf safe)")),
                        M("resource", "printf safe", "words", L("printf", "safe")))));
        }

        static Stream<String> delimiterOrQuoteConfusion() {
            return Stream.of(
                "(printf safe # ) ignored\nscan_probe)",
            "{ printf safe; # } ignored\nscan_probe; }",
            "echo \"$(printf \"'\"; scan_probe)\"",
            "echo \"$(printf \"%s\" \"$(printf \")\")\"; scan_probe)\"");
        }

        @ParameterizedTest(name = "does not lose commands through delimiter or quote confusion: {0}")
        @MethodSource("delimiterOrQuoteConfusion")
        void doesNotLoseCommandsThroughDelimiterOrQuoteConfusion(String source) {
            Scan.Result result = Scan.scan(source);
            expect(result.kind()).toBe("scanned");
            if (result instanceof Scan.Opaque o) throw new IllegalStateException(o.reason());
            expect(heads(commands(result))).toContain("scan_probe");
        }
    }

    @Nested
    @DisplayName("Bash real-shell differential grammar")
    class DifferentialGrammar {
        static final List<String> probes = List.of("scan_first", "scan_second", "scan_third");
        static final List<String> words = List.of(
            "scan_first",
            "'scan_first'",
            "s\"can_\"first",
            "scan_first 'literal; $(not_a_command)'",
            "X=value scan_first",
            "X=\"$(scan_second)\" scan_first",
            "scan_first \"$(scan_second)\"",
            "scan_first `scan_second`",
            "scan_first \"$(printf \"'\"; scan_second)\"");
        static final List<UnaryOperator<String>> contexts = List.of(
            source -> source,
            source -> "\n\n" + source + "\n\n",
            source -> source + "; scan_third",
            source -> source + " && scan_third",
            source -> source + " | scan_third",
            source -> "(" + source + ")",
            source -> "{ " + source + "; }",
            source -> "scan_third \"$(" + source + ")\"",
            source -> "if true; then " + source + "; fi",
            source -> "Y=\"$(" + source + ")\" scan_third",
            source -> source + " >/dev/null");

        static Stream<Arguments> cases() {
            List<Arguments> out = new ArrayList<>();
            for (String shell : List.of("bash", "zsh", which("dash") != null ? "dash" : "sh")) {
                List<String> base = new ArrayList<>(words);
                if (shell.equals("bash") || shell.equals("zsh")) {
                    base.add("scan_first <(scan_second)");
                    base.add("values=(value \"$(scan_second)\"); scan_first");
                }
                for (String source : base) for (UnaryOperator<String> context : contexts) out.add(Arguments.of(shell, context.apply(source)));
            }
            return out.stream();
        }

        @ParameterizedTest(name = "{0}: {1}")
        @MethodSource("cases")
        void differential(String shell, String source) {
            String executable = which(shell);
            Assumptions.assumeTrue(executable != null, shell + " not installed");
            StringBuilder script = new StringBuilder();
            for (String name : probes) script.append(name).append("() { printf '").append(name).append("\\n' >&2; }; ");
            Exec execution = spawnSync(shellCommand(shell, executable, script + source));
            expect(execution.exitCode()).toBe(0);
            List<String> observed = List.of(execution.stderr().trim().split("\n", -1));
            expect(observed.size()).toBeGreaterThan(0);
            expect(observed.stream().allMatch(probes::contains)).toBe(true);
            Scan.Result result = Scan.scan(source);
            expect(result.kind()).toBe("scanned");
            if (result instanceof Scan.Opaque o) throw new IllegalStateException(o.reason());
            for (String name : observed) expect(heads(commands(result))).toContain(name);
        }
    }

    @Nested
    @DisplayName("Bash real-shell redirect-only statements")
    class RedirectOnlyStatements {
        static Stream<Arguments> cases() {
            List<Arguments> out = new ArrayList<>();
            for (String shell : List.of("bash", "zsh"))
                for (String source : List.of(
                        "VALUE=ok >/dev/null; scan_probe",
            ">/dev/null; scan_probe",
            "(scan_probe) >/dev/null",
            "{ scan_probe; } >/dev/null",
            "{ scan_probe; } >$(scan_target)",
            "VALUE=ok >$(scan_target); scan_probe"))
                    out.add(Arguments.of(shell, source));
            return out.stream();
        }

        @ParameterizedTest(name = "{0} preserves commands around redirect-only syntax: {1}")
        @MethodSource("cases")
        void preservesCommandsAroundRedirectOnlySyntax(String shell, String source) {
            String executable = which(shell);
            Assumptions.assumeTrue(executable != null, shell + " not installed");
            Exec execution = spawnSync(shellCommand(
                shell,
                executable,
                "scan_probe() { printf 'scan_probe\\n' >&2; }; scan_target() { printf 'scan_target\\n' >&2; printf /dev/null; }; "
                    + source));
            expect(execution.exitCode()).toBe(0);
            expect(execution.stdout()).toBe("");
            List<String> observed = new ArrayList<>(List.of(execution.stderr().trim().split("\n", -1)));
            Collections.sort(observed);
            expect(observed).toEqual(source.contains("scan_target") ? L("scan_probe", "scan_target") : L("scan_probe"));
            Scan.Result result = Scan.scan(source);
            expect(result.kind()).toBe("scanned");
            if (result instanceof Scan.Opaque) return;
            List<String> plain = new ArrayList<>(heads(commands(result).stream().filter(c -> c.redirectPrefixEnd == null).toList()));
            Collections.sort(plain);
            expect(plain).toEqual(observed);
            expect(commands(result).stream().anyMatch(c -> c.redirectPrefixEnd != null)).toBe(true);
        }
    }
}
