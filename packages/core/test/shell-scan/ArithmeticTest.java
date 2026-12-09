package opencode.core.shell;

import static effect4j.test.Expect.*;
import static opencode.core.shell.ScanTestSupport.*;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Port of packages/core/test/shell-scan/arithmetic.test.ts. */
class ArithmeticTest {
    @Nested
    @DisplayName("Bash arithmetic expansions")
    class ArithmeticExpansions {
        static Stream<String> preserved() {
            return Stream.of(
                "$((1+1))",
            "$((1 + 1))",
            "$(((1 + 2) * (3 + (4))))",
            "$((value + $other + ${third}))",
            "$((value += 2, value > 1 ? value << 2 : ~value))",
            "$((16#ff & 0xff | 2 ** 3))",
            "$((1 + $((2 * 3))))",
            "$((1 + \\\n2))",
            "$((1 +\n2))",
            "$((1 + ${value:-2}))",
            "$((array[index]))",
            "$((1 + $[2]))",
            "$((1 + \"2\"))",
            "$((1 + '2'))");
        }

        @ParameterizedTest(name = "preserves arithmetic without evaluating it: {0}")
        @MethodSource("preserved")
        void preservesArithmeticWithoutEvaluatingIt(String expression) {
            for (String argument : List.of(expression, "\"" + expression + "\"")) {
                expect(obj(Scan.scan("echo " + argument)))
                    .toEqual(M(
                        "kind", "scanned",
                        "commands", L(M(
                            "resource", "echo " + argument,
                            "words", L("echo", expression),
                            "rawWords", L("echo", argument)))));
            }
        }

        static Stream<String> explicitCommands() {
            return Stream.of(
                "$((1 + $(printf 2)))",
            "$((1 + `printf 2`))",
            "$((1 + $((2 * $(printf 2)))))",
            "$((1 + $(printf \"%s\" \"$(printf 2)\")))",
            "$((array[$(printf 2)]))",
            "$((1 + `printf \\2`))");
        }

        @ParameterizedTest(name = "reports explicit commands inside arithmetic: {0}")
        @MethodSource("explicitCommands")
        void reportsExplicitCommandsInsideArithmetic(String expression) {
            for (String argument : List.of(expression, "\"" + expression + "\"")) {
                Scan.Result result = Scan.scan("echo " + argument + "; pwd");
                expect(result.kind()).toBe("scanned");
                if (result instanceof Scan.Opaque) return;
                List<Scan.Command> commands = commands(result);
                expect(commands.get(0).toMap())
                    .toEqual(M(
                        "resource", "echo " + argument,
                        "words", L("echo", expression),
                        "rawWords", L("echo", argument)));
                expect(heads(commands.subList(1, commands.size() - 1)))
                    .toEqual(expression.contains("\"$(printf") ? L("printf", "printf") : L("printf"));
                expect(at(commands, -1).toMap())
                    .toEqual(M("resource", "pwd", "words", L("pwd"), "rawWords", L("pwd")));
            }
        }

        static Stream<String> existingContexts() {
            return Stream.of(
                "VALUE=$((1 + $(printf 2))) echo ok >\"$((3 + $(printf 4)))\"",
            "echo \"$(echo $((1 + $(printf 2))))\"",
            "{ echo \"$((1 + $(printf 2)))\"; }",
            "(echo \"$((1 + $(printf 2)))\")",
            "if true; then echo \"$((1 + $(printf 2)))\"; fi");
        }

        @ParameterizedTest(name = "recognizes arithmetic in existing shell contexts: {0}")
        @MethodSource("existingContexts")
        void recognizesArithmeticInExistingShellContexts(String source) {
            Scan.Result result = Scan.scan(source);
            expect(result.kind()).toBe("scanned");
            if (result instanceof Scan.Opaque) return;
            expect(heads(commands(result))).toContain("printf");
            expect(heads(commands(result))).toContain("echo");
        }

        @Test
        @DisplayName("does not expand arithmetic inside single quotes")
        void doesNotExpandArithmeticInsideSingleQuotes() {
            expect(obj(Scan.scan("echo '$((1 + $(ignored)))'")))
                .toEqual(M(
                    "kind", "scanned",
                    "commands", L(M(
                        "resource", "echo '$((1 + $(ignored)))'",
                        "words", L("echo", "$((1 + $(ignored)))"),
                        "rawWords", L("echo", "'$((1 + $(ignored)))'")))));
        }

        static Stream<String> malformed() {
            return Stream.of(
                "echo $((1 + 2)",
            "echo $(((1 + 2))",
            "echo $((1 + $(printf 2))) &&",
            "echo $((1 + $(printf 2 &&)))",
            "echo $((1; printf 2))");
        }

        @ParameterizedTest(name = "rejects malformed arithmetic syntax: {0}")
        @MethodSource("malformed")
        void rejectsMalformedArithmeticSyntax(String source) {
            expect(Scan.scan(source).kind()).toBe("opaque");
        }

        @Test
        @DisplayName("bounds arithmetic nesting, input size, and repeated conditional work")
        void boundsArithmeticNestingInputSizeAndRepeatedConditionalWork() {
            expect(Scan.scan("echo $((" + "(".repeat(33) + "1" + ")".repeat(33) + "))").kind()).toBe("opaque");
            expect(Scan.scan("echo " + "$((".repeat(33) + "1" + "))".repeat(33)).kind()).toBe("opaque");
            expect(Scan.scan("echo $((" + "1+".repeat(32 * 1024) + "1))").kind()).toBe("opaque");
            String source = "printf " + "1".repeat(1024);
            for (int i = 0; i < 16; i++) source = "if true; then echo $((1 + $(" + source + "))); fi";
            expect(Scan.scan(source).kind()).toBe("scanned");
            expect(Scan.scan("echo $((1+1))").kind()).toBe("scanned");
        }
    }

    @Nested
    @DisplayName("Bash arithmetic real-shell oracle")
    class RealShellOracle {
        static final List<String[]> expressions = List.of(
            new String[] {"$((1+1))", "2"},
            new String[] {"$(((1 + 2) * (3 + (4))))", "21"},
            new String[] {"$((value + $other + ${third}))", "9"},
            new String[] {"$((value += 2, value > 1 ? value << 2 : ~value))", "16"},
            new String[] {"$(((16#ff & 0xff) | (2 ** 3)))", "255"},
            new String[] {"$((1 + $((2 * 3))))", "7"},
            new String[] {"$((1 + $(scan_probe)))", "3"},
            new String[] {"$((1 + `scan_probe`))", "3"},
            new String[] {"$(((1 + $(scan_probe)) * $((2 + $(scan_probe)))))", "12"},
            new String[] {"$((1 + $(printf \"%s\" \"$(scan_probe)\")))", "3"});

        static Stream<Arguments> cases() {
            List<Arguments> out = new ArrayList<>();
            for (String shell : List.of("bash", "zsh"))
                for (String[] e : expressions) out.add(Arguments.of(shell, e[0], e[1]));
            return out.stream();
        }

        @ParameterizedTest(name = "{0} evaluates {1} independently")
        @MethodSource("cases")
        void evaluatesIndependently(String shell, String expression, String output) {
            String executable = which(shell);
            Assumptions.assumeTrue(executable != null, shell + " not installed");
            for (String argument : List.of(expression, "\"" + expression + "\"")) {
                String source = "value=2; other=3; third=4; printf '%s\\n' " + argument;
                Exec execution = spawnSync(shellCommand(
                    shell,
                    executable,
                    "scan_probe() { printf 'scan_probe\\n' >&2; printf 2; }; " + source));
                expect(execution.exitCode()).toBe(0);
                expect(execution.stdout()).toBe(output + "\n");
                Scan.Result result = Scan.scan(source);
                expect(result.kind()).toBe("scanned");
                if (result instanceof Scan.Opaque) return;
                List<String> observed = new ArrayList<>();
                for (String line : execution.stderr().trim().split("\n", -1)) if (!line.isEmpty()) observed.add(line);
                int probes = expression.split(Pattern.quote("scan_probe"), -1).length - 1;
                expect(observed).toEqual(java.util.Collections.nCopies(probes, "scan_probe"));
                List<Scan.Command> commands = commands(result);
                expect(commands.stream().filter(c -> "scan_probe".equals(c.words.isEmpty() ? null : c.words.get(0))).toList())
                    .toHaveLength(observed.size());
                expect(commands.get(0).words).toEqual(L("printf", "%s\\n", expression));
            }
        }
    }
}
