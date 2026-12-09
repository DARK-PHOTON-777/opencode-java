package opencode.core.shell;

import static effect4j.test.Expect.*;
import static opencode.core.shell.ScanTestSupport.*;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Port of packages/core/test/shell-scan/generated.test.ts. */
class GeneratedTest {
    static final List<Object[]> staticCommands = List.of(
        new Object[] {"git status", L("git", "status")},
        new Object[] {"printf ok", L("printf", "ok")},
        new Object[] {"curl example.com", L("curl", "example.com")});

    @Nested
    @DisplayName("ShellScan generated properties")
    class GeneratedProperties {
        @Test
        @DisplayName("decomposes every combination of static commands and separators")
        void decomposesEveryCombinationOfStaticCommandsAndSeparators() {
            List<String> separators = List.of(" ; ", " && ", " || ", " | ", " |& ", "\n");

            for (Object[] l : staticCommands)
                for (String separator : separators)
                    for (Object[] r : staticCommands) {
                        String left = (String) l[0];
                        String right = (String) r[0];
                        expect(obj(Scan.scan(left + separator + right)))
                            .toMatchObject(M(
                                "kind", "scanned",
                                "commands", L(
                                    M("resource", left, "words", l[1]),
                                    M("resource", right, "words", r[1]))));
                    }
        }

        @Test
        @DisplayName("keeps quoted and escaped separators in arguments")
        void keepsQuotedAndEscapedSeparatorsInArguments() {
            List<String> literals = List.of(";", "|", "&", "#", "<", ">");
            List<String[]> forms = new ArrayList<>();
            for (String literal : literals) {
                forms.add(new String[] {"'left" + literal + "right'", "left" + literal + "right"});
                forms.add(new String[] {"\"left" + literal + "right\"", "left" + literal + "right"});
                forms.add(new String[] {"left\\" + literal + "right", "left" + literal + "right"});
            }

            for (String[] form : forms) {
                expect(obj(Scan.scan("printf %s " + form[0])))
                    .toMatchObject(M(
                        "kind", "scanned",
                        "commands", L(M("resource", "printf %s " + form[0], "words", L("printf", "%s", form[1])))));
            }
        }

        @Test
        @DisplayName("fails closed when valid commands are mutated with malformed syntax")
        void failsClosedWhenValidCommandsAreMutatedWithMalformedSyntax() {
            List<UnaryOperator<String>> mutate = List.of(
                command -> command + " \"unterminated",
                command -> command + " 'unterminated",
                command -> command + " \\",
                command -> command + " &&",
                command -> "| " + command,
                command -> command + " || || printf reached",
                command -> command + " >",
                command -> command + " > > output");

            for (Object[] c : staticCommands)
                for (UnaryOperator<String> mutation : mutate)
                    expect(Scan.scan(mutation.apply((String) c[0])).kind()).toBe("opaque");
        }

        @Test
        @DisplayName("retains generated dynamic command heads without resolving them")
        void retainsGeneratedDynamicCommandHeadsWithoutResolvingThem() {
            List<String> heads = List.of("$COMMAND", "${COMMAND}", "pre$COMMAND", "\"$COMMAND\"", "$(printf git)", "`printf git`");
            List<String> tails = List.of("status", "--version", "-rf /");

            for (String head : heads)
                for (String tail : tails) {
                    Scan.Result result = Scan.scan(head + " " + tail);
                    expect(result.kind()).toBe("scanned");
                    if (result instanceof Scan.Opaque) return;
                    expect(commands(result).get(0).rawWords.get(0)).toBe(head);
                    expect(commands(result).get(0).words.get(0)).toBe(head.replace("\"", ""));
                }
        }

        @Test
        @DisplayName("keeps wrappers and shell evaluators at their delegated boundary")
        void keepsWrappersAndShellEvaluatorsAtTheirDelegatedBoundary() {
            List<String> prefixes = List.of("", "FOO=bar ", "FOO=bar BAR=baz ");
            List<String> wrapped = List.of(
                "command git status",
                "builtin printf ok",
                "exec git status",
                "env FOO=bar git status",
                "sudo git status",
                "nice git status",
                "nohup git status",
                "xargs rm",
                "source ./script.sh",
                ". ./script.sh",
                "trap 'git status' EXIT",
                "eval 'git status'",
                "bash -c 'git status'",
                "/bin/sh ./script.sh");

            for (String prefix : prefixes) {
                for (String command : wrapped) expect(Scan.scan(prefix + command).kind()).toBe("scanned");
                expect(Scan.scan(prefix + "time git status").kind()).toBe("scanned");
            }
        }
    }

    @Nested
    @DisplayName("ShellScan generated PowerShell properties")
    class GeneratedPowerShellProperties {
        @Test
        @DisplayName("decomposes every combination of static commands and separators")
        void decomposesEveryCombinationOfStaticCommandsAndSeparators() {
            List<Object[]> commands = List.of(
                new Object[] {"Get-ChildItem", L("Get-ChildItem")},
                new Object[] {"Write-Output ok", L("Write-Output", "ok")},
                new Object[] {"Get-Content input.txt", L("Get-Content", "input.txt")});
            List<String> separators = List.of("; ", " | ", "\n");

            for (Object[] l : commands)
                for (String separator : separators)
                    for (Object[] r : commands) {
                        String left = (String) l[0];
                        String right = (String) r[0];
                        expect(obj(Scan.scanPowerShell(left + separator + right)))
                            .toMatchObject(M(
                                "kind", "scanned",
                                "commands", L(
                                    M("resource", left, "words", l[1]),
                                    M("resource", right, "words", r[1]))));
                    }
        }

        @Test
        @DisplayName("keeps quoted and escaped separators in arguments")
        void keepsQuotedAndEscapedSeparatorsInArguments() {
            List<String> literals = List.of(";", "|", "&", "#", "<", ">");
            List<String[]> forms = new ArrayList<>();
            for (String literal : literals) {
                forms.add(new String[] {"'left" + literal + "right'", "left" + literal + "right"});
                forms.add(new String[] {"\"left" + literal + "right\"", "left" + literal + "right"});
                forms.add(new String[] {"left`" + literal + "right", "left" + literal + "right"});
            }

            for (String[] form : forms) {
                expect(obj(Scan.scanPowerShell("Write-Output " + form[0])))
                    .toMatchObject(M(
                        "kind", "scanned",
                        "commands", L(M("resource", "Write-Output " + form[0], "words", L("Write-Output", form[1])))));
            }
        }

        @Test
        @DisplayName("fails closed when valid commands are mutated with malformed syntax")
        void failsClosedWhenValidCommandsAreMutatedWithMalformedSyntax() {
            List<String> mutations = List.of(
                "Write-Output ok \"unterminated",
                "Write-Output ok 'unterminated",
                "Write-Output ok`",
                "Write-Output ok |",
                "Write-Output ok || || Write-Output reached",
                "Write-Output ok >");

            for (String command : mutations) expect(Scan.scanPowerShell(command).kind()).toBe("opaque");
        }

        @Test
        @DisplayName("distinguishes variable expressions from delegated execution")
        void distinguishesVariableExpressionsFromDelegatedExecution() {
            List<String> expressions = List.of("$Command", "${Command}");
            List<String> delegated = List.of(
                "& git status",
                "& $Command status",
                ". ./script.ps1",
                "Invoke-Expression 'git status'",
                "iex 'git status'",
                "Import-Module ./module.psm1",
                "./script.ps1 -Force");
            List<String> shells = List.of("powershell", "powershell.exe", "pwsh", "pwsh.exe");
            List<String> switches = List.of("-Command", "-c", "-EncodedCommand", "-e", "-File", "-f");

            for (String command : expressions)
                expect(obj(Scan.scanPowerShell(command))).toEqual(M("kind", "scanned", "commands", L()));
            for (String command : delegated) expect(Scan.scanPowerShell(command).kind()).toBe("scanned");
            for (String shell : shells)
                for (String flag : switches)
                    expect(Scan.scanPowerShell(shell + " " + flag + " 'git status'").kind()).toBe("scanned");
        }

        @Test
        @DisplayName("extracts nested commands in directory expressions without evaluating variables")
        void extractsNestedCommandsInDirectoryExpressionsWithoutEvaluatingVariables() {
            List<String> locations = List.of("Set-Location", "cd", "chdir", "sl", "Push-Location");
            List<String> expressions = List.of("$(Resolve-Path ..)", "(Resolve-Path ..)");
            List<String> variables = List.of("$target", "$PWD/project", "$HOME/project", "$PSHOME/Modules", "$env:TEMP/project");

            for (String location : locations) {
                for (String target : expressions)
                    expect(obj(Scan.scanPowerShell(location + " " + target)))
                        .toMatchObject(M(
                            "kind", "scanned",
                            "commands", L(
                                M("resource", location + " " + target, "words", L(location, target)),
                                M("resource", "Resolve-Path ..", "words", L("Resolve-Path", "..")))));
                for (String target : variables)
                    expect(obj(Scan.scanPowerShell(location + " " + target)))
                        .toMatchObject(M(
                            "kind", "scanned",
                            "commands", L(M("resource", location + " " + target, "words", L(location, target)))));
            }
        }
    }
}
