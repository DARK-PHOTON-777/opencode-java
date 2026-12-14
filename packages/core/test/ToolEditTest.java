package opencode.core;

import static effect4j.test.Expect.expect;

import effect4j.Effect;
import effect4j.test.T;
import effect4j.test.Tmp;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import opencode.ai.Tool;
import opencode.ai.schema.Tools.ToolDefinition;
import opencode.core.ToolWriteTest.Fixture;
import opencode.core.ToolWriteTest.Settled;
import opencode.core.tool.plugin.Edit;
import opencode.schema.FileDiff.Info;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Port of core/test/tool-edit.test.ts. See {@link ToolWriteTest} for the harness notes: the tool is driven through
 * {@link Edit#execute} with the shared {@link Fixture}.
 */
@DisplayName("EditTool")
public final class ToolEditTest {

    private static Effect<Edit.Result, Object> call(Fixture fixture, String path, String oldString, String newString) {
        return call(fixture, path, oldString, newString, null);
    }

    private static Effect<Edit.Result, Object> call(Fixture fixture, String path, String oldString, String newString,
            Boolean replaceAll) {
        return Edit.execute(fixture.fileMutation, fixture.fileWrite, fixture, new Edit.Input(path, oldString,
                newString, replaceAll), fixture.invocation());
    }

    private static List<Info> files(Map<String, Object> metadata) {
        return ToolWriteTest.files(metadata);
    }

    private static List<String> actions(Fixture fixture) {
        return fixture.assertions.stream().map(a -> a.action()).toList();
    }

    private static Map<String, Object> error(String type, String message) {
        return Map.of("status", "error", "error", Map.of("type", type, "message", message));
    }

    private static Map<String, Object> toolError(String message) {
        return error("tool.execution", message);
    }

    private static String readFile(Path path) throws IOException {
        return Files.readString(path);
    }

    @Test
    @DisplayName("registers and replaces relative exact text through FileMutation once")
    void registersAndReplacesRelativeExactTextThroughFileMutationOnce() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            Path target = tmp.path.resolve("hello.txt");
            Files.writeString(target, "before\nrest\n");
            // Upstream also lists the codemode `execute` entry, and filters the tools a deny rule hides from the
            // registry; neither is ported, so only the edit definition is checked.
            ToolDefinition definition = Tool.compiled(Edit.tool(edit.fileMutation, edit.fileWrite, edit,
                    call -> new FileAccess.Invocation(ToolWriteTest.SESSION, call.id()))).definition();
            expect(definition.name()).toBe("edit");
            expect(definition.outputSchema()).toEqual(Map.of("type", "string"));

            Settled settled = ToolWriteTest.settle(call(edit, "hello.txt", "before", "after"));
            expect(settled.status()).toBe("completed");
            expect(settled.toMap().get("content")).toEqual(List.of(Map.of("type", "text", "text",
                    "Edited hello.txt (1 replacement)")));
            expect(settled.output()).toBe("Edited hello.txt (1 replacement)");
            List<Info> files = files(settled.metadata());
            expect(files.get(0).file()).toBe("hello.txt");
            expect(files.get(0).status()).toBe("modified");
            expect(files.get(0).additions()).toBe(1);
            expect(files.get(0).deletions()).toBe(1);
            expect(files.get(0).patch().contains("-before\n+after")).toBeTrue();
            expect(readFile(target)).toBe("after\nrest\n");
            expect(edit.assertions.size()).toBe(1);
            expect(edit.assertions.get(0).sessionID()).toBe(ToolWriteTest.SESSION);
            expect(edit.assertions.get(0).action()).toBe("edit");
            expect(edit.assertions.get(0).resources()).toEqual(List.of("hello.txt"));
            expect(edit.assertions.get(0).save()).toEqual(List.of("*"));
            expect(files(edit.assertions.get(0).metadata()).get(0).patch().contains("-before\n+after")).toBeTrue();
            expect(edit.writes).toEqual(List.of(target.toRealPath().toString()));
            return null;
        });
    }

    @Test
    @DisplayName("returns the diff for final formatted content")
    void returnsTheDiffForFinalFormattedContent() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            Path target = tmp.path.resolve("formatted.txt");
            edit.formatFile = file -> Fixture.io(() -> {
                Files.writeString(Path.of(file), Files.readString(Path.of(file)).replace("after", "AFTER"));
                return true;
            });
            Files.writeString(target, "before\n");
            Settled settled = ToolWriteTest.settle(call(edit, "formatted.txt", "before", "after"));
            expect(settled.status()).toBe("completed");
            expect(files(settled.metadata()).get(0).patch().contains("-before\n+AFTER")).toBeTrue();
            expect(readFile(target)).toBe("AFTER\n");
            return null;
        });
    }

    @Test
    @DisplayName("accepts an absolute file path inside the active Location")
    void acceptsAnAbsoluteFilePathInsideTheActiveLocation() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            Path target = tmp.path.resolve("absolute.txt");
            Files.writeString(target, "before");
            Settled settled = ToolWriteTest.settle(call(edit, target.toString(), "before", "after"));
            expect(settled.status()).toBe("completed");
            expect(actions(edit)).toEqual(List.of("edit"));
            expect(readFile(target)).toBe("after");
            return null;
        });
    }

    @Test
    @DisplayName("edits an external symlink target with only its in-location permission")
    void editsAnExternalSymlinkTargetWithOnlyItsInLocationPermission() {
        T.live(() -> {
            Tmp.Dir active = Tmp.dir();
            Tmp.Dir outside = Tmp.dir();
            Path target = outside.path.resolve("external.txt");
            Files.writeString(target, "before");
            Files.createSymbolicLink(active.path.resolve("link.txt"), target);
            Fixture edit = new Fixture(active.path);
            Settled settled = ToolWriteTest.settle(call(edit, "link.txt", "before", "after"));
            expect(settled.status()).toBe("completed");
            expect(actions(edit)).toEqual(List.of("edit"));
            expect(edit.assertions.get(0).resources()).toEqual(List.of("link.txt"));
            expect(readFile(target)).toBe("after");
            return null;
        });
    }

    @Test
    @DisplayName("approves an explicit external absolute path before edit")
    void approvesAnExplicitExternalAbsolutePathBeforeEdit() {
        T.live(() -> {
            Tmp.Dir active = Tmp.dir();
            Tmp.Dir outside = Tmp.dir();
            Path target = outside.path.resolve("external.txt");
            Files.writeString(target, "before");
            Fixture edit = new Fixture(active.path);
            Settled settled = ToolWriteTest.settle(call(edit, target.toString(), "before", "after"));
            expect(settled.status()).toBe("completed");
            expect(actions(edit)).toEqual(List.of("external_directory", "edit"));
            expect(readFile(target)).toBe("after");
            expect(edit.writes.size()).toBe(1);
            return null;
        });
    }

    @Test
    @DisplayName("does not write when external_directory or edit approval is denied")
    void doesNotWriteWhenExternalDirectoryOrEditApprovalIsDenied() {
        T.live(() -> {
            Tmp.Dir active = Tmp.dir();
            Tmp.Dir outside = Tmp.dir();
            Path external = outside.path.resolve("denied.txt");
            Files.writeString(external, "before");
            Fixture edit = new Fixture(active.path);
            edit.denyAction = "external_directory";
            expect(ToolWriteTest.settle(call(edit, external.toString(), "before", "after")).toMap()).toEqual(
                    error("permission.rejected", "Permission denied: external_directory"));
            expect(actions(edit)).toEqual(List.of("external_directory"));
            expect(edit.successfulReads).toBe(0);
            expect(edit.writes).toEqual(List.of());

            Fixture deniedEdit = new Fixture(active.path);
            deniedEdit.denyAction = "edit";
            expect(ToolWriteTest.settle(call(deniedEdit, external.toString(), "before", "after")).toMap()).toEqual(
                    error("permission.rejected", "Permission denied: edit"));
            expect(actions(deniedEdit)).toEqual(List.of("external_directory", "edit"));
            expect(deniedEdit.successfulReads).toBe(1);
            expect(deniedEdit.writes).toEqual(List.of());
            expect(readFile(external)).toBe("before");
            return null;
        });
    }

    @Test
    @DisplayName("denied edit does not disclose whether oldString matches")
    void deniedEditDoesNotDiscloseWhetherOldStringMatches() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            edit.denyAction = "edit";
            Files.writeString(tmp.path.resolve("secret.txt"), "secret content");
            Settled matching = ToolWriteTest.settle(call(edit, "secret.txt", "secret content", "replacement"));
            Settled missing = ToolWriteTest.settle(call(edit, "secret.txt", "not present", "replacement"));
            expect(matching.toMap()).toEqual(error("permission.rejected", "Permission denied: edit"));
            expect(missing.toMap()).toEqual(matching.toMap());
            expect(actions(edit)).toEqual(List.of("edit", "edit"));
            expect(edit.successfulReads).toBe(2);
            expect(edit.writes).toEqual(List.of());
            return null;
        });
    }

    @Test
    @DisplayName("rejects no-op, empty, missing, and ambiguous exact replacements")
    void rejectsNoOpEmptyMissingAndAmbiguousExactReplacements() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            Files.writeString(tmp.path.resolve("matches.txt"), "same same");
            expect(ToolWriteTest.settle(call(edit, "matches.txt", "same", "same")).toMap()).toEqual(
                    toolError("No changes to apply: oldString and newString are identical."));
            expect(ToolWriteTest.settle(call(edit, "matches.txt", "", "after")).toMap()).toEqual(
                    toolError("oldString must not be empty. Use write to create or overwrite a file."));
            expect(ToolWriteTest.settle(call(edit, "matches.txt", "missing", "after")).toMap()).toEqual(
                    toolError("Could not find oldString in matches.txt. It must match exactly, including whitespace and "
                            + "indentation."));
            expect(ToolWriteTest.settle(call(edit, "matches.txt", "same", "after")).toMap()).toEqual(
                    toolError("Found 2 matches for oldString, but expected exactly one. Add more surrounding context to "
                            + "make oldString unique, or set replaceAll to true to replace every occurrence."));
            expect(edit.writes).toEqual(List.of());
            return null;
        });
    }

    @Test
    @DisplayName("points a missed oldString at the closest lines, or at newString already applied, when read is allowed")
    void pointsAMissedOldStringAtTheClosestLinesOrAtNewStringAlreadyApplied() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            Files.writeString(tmp.path.resolve("miss.ts"),
                    "import { a } from './a'\n\nexport function run() {\n  const value = a()\n  return value + 1\n}\n");
            String missed = "Could not find oldString in miss.ts. It must match exactly, including whitespace and indentation.";
            expect(ToolWriteTest.settle(call(edit, "miss.ts", "export function run() {\n\tconst value = a()\n\treturn value + 2\n}", "x"))
                    .toMap()).toEqual(toolError(missed + "\n\nThe closest lines in the file:\n3: export function run() {\n"
                    + "4:   const value = a()\n5:   return value + 1\n6: }"));
            expect(ToolWriteTest.settle(call(edit, "miss.ts", "  return value + 2", "  return value + 1")).toMap())
                    .toEqual(toolError(missed));
            expect(ToolWriteTest.settle(call(edit, "miss.ts", "const value = b()", "  const value = a()\n  return value + 1"))
                    .toMap()).toEqual(toolError(missed + "\n\nnewString is already in the file, so this edit may already be applied."));
            expect(ToolWriteTest.settle(call(edit, "miss.ts", "nothing like it", "anything")).toMap())
                    .toEqual(toolError(missed));
            expect(ToolWriteTest.settle(call(edit, "miss.ts", "import { a } from './a'\n\n\n\n\n\n", "x")).toMap())
                    .toEqual(toolError(missed + "\n\nThe closest lines in the file:\n1: import { a } from './a'"));
            edit.readAllowed = false;
            expect(ToolWriteTest.settle(call(edit, "miss.ts", "export function run() {\n\tconst value = a()\n\treturn value + 2\n}", "x"))
                    .toMap()).toEqual(toolError(missed));
            expect(edit.writes).toEqual(List.of());
            return null;
        });
    }

    @Test
    @DisplayName("returns specific missing file and directory errors")
    void returnsSpecificMissingFileAndDirectoryErrors() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            Files.createDirectories(tmp.path.resolve("src"));
            expect(ToolWriteTest.settle(call(edit, "missing.ts", "before", "after")).toMap())
                    .toEqual(toolError("File not found: missing.ts"));
            expect(ToolWriteTest.settle(call(edit, "src", "before", "after")).toMap())
                    .toEqual(toolError("Path is a directory, not a file: src"));
            expect(edit.writes).toEqual(List.of());
            return null;
        });
    }

    @Test
    @DisplayName("replaces every exact occurrence when replaceAll is true")
    void replacesEveryExactOccurrenceWhenReplaceAllIsTrue() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            Path target = tmp.path.resolve("all.txt");
            Files.writeString(target, "same same same");
            Settled settled = ToolWriteTest.settle(call(edit, "all.txt", "same", "after", true));
            expect(settled.status()).toBe("completed");
            expect(settled.output()).toBe("Edited all.txt (3 replacements)");
            expect(readFile(target)).toBe("after after after");
            expect(edit.writes.size()).toBe(1);
            return null;
        });
    }

    @Test
    @DisplayName("normalizes Unicode typography only after exact matching fails")
    void normalizesUnicodeTypographyOnlyAfterExactMatchingFails() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            Path target = tmp.path.resolve("unicode.txt");
            Files.writeString(target, "exact - match\ncurly “quotes”\nminus − one\nspace here\nexact − match\n");
            Settled normalized = ToolWriteTest.settle(call(edit, "unicode.txt",
                    "curly \"quotes\"\nminus - one\nspace here", "normalized"));
            expect(normalized.status()).toBe("completed");
            Settled exact = ToolWriteTest.settle(call(edit, "unicode.txt", "exact - match", "selected"));
            expect(exact.status()).toBe("completed");
            expect(readFile(target)).toBe("selected\nnormalized\nexact − match\n");
            return null;
        });
    }

    @Test
    @DisplayName("ignores trailing whitespace while preserving untouched lines")
    void ignoresTrailingWhitespaceWhilePreservingUntouchedLines() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            Path target = tmp.path.resolve("whitespace.txt");
            Files.writeString(target, "before  \nmatch  \nnext\t\nafter  \n");
            Settled settled = ToolWriteTest.settle(call(edit, "whitespace.txt", "match\nnext", "changed"));
            expect(settled.status()).toBe("completed");
            expect(readFile(target)).toBe("before  \nchanged\nafter  \n");
            return null;
        });
    }

    @Test
    @DisplayName("uses non-overlapping trailing-whitespace matches and preserves CRLF")
    void usesNonOverlappingTrailingWhitespaceMatchesAndPreservesCrlf() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            Path overlap = tmp.path.resolve("overlap.txt");
            Path windows = tmp.path.resolve("windows.txt");
            Files.writeString(overlap, "a  \na  \na  \n");
            Files.writeString(windows, "a  \r\nb\t\r\n");
            Settled replaced = ToolWriteTest.settle(call(edit, "overlap.txt", "a\na", "x", true));
            expect(replaced.status()).toBe("completed");
            expect(replaced.output()).toBe("Edited overlap.txt (1 replacement)");
            ToolWriteTest.settle(call(edit, "windows.txt", "a\nb", "x"));
            expect(readFile(overlap)).toBe("x\na  \n");
            expect(readFile(windows)).toBe("x\r\n");
            return null;
        });
    }

    @Test
    @DisplayName("preserves BOM and CRLF line endings")
    void preservesBomAndCrlfLineEndings() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            Path target = tmp.path.resolve("windows.txt");
            edit.formatFile = file -> Fixture.io(() -> {
                Files.writeString(Path.of(file), Files.readString(Path.of(file)).replaceFirst("^\uFEFF", ""));
                return true;
            });
            Files.writeString(target, "﻿before\r\nrest\r\n");
            ToolWriteTest.settle(call(edit, "windows.txt", "before\nrest", "after\nrest"));
            expect(readFile(target)).toBe("﻿after\r\nrest\r\n");
            return null;
        });
    }

    @Test
    @DisplayName("refuses to rewrite a file that is not valid UTF-8")
    void refusesToRewriteAFileThatIsNotValidUtf8() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            Path target = tmp.path.resolve("Invoice.java");
            // "// José" in Latin-1, far from the edited line.
            byte[] head = "// Jos".getBytes(StandardCharsets.US_ASCII);
            byte[] bytes = new byte[head.length + 2 + "int MAX = 10;\n".length()];
            System.arraycopy(head, 0, bytes, 0, head.length);
            bytes[head.length] = (byte) 0xE9;
            bytes[head.length + 1] = '\n';
            System.arraycopy("int MAX = 10;\n".getBytes(StandardCharsets.US_ASCII), 0, bytes, head.length + 2,
                    "int MAX = 10;\n".length());
            Files.write(target, bytes);
            Settled settled = ToolWriteTest.settle(call(edit, "Invoice.java", "MAX = 10", "MAX = 25"));
            expect(settled.status()).toBe("error");
            expect(settled.errorMessage().contains("Unable to edit Invoice.java: file is not valid UTF-8.")).toBeTrue();
            expect(edit.writes).toEqual(List.of());
            expect(java.util.Arrays.equals(Files.readAllBytes(target), bytes)).toBeTrue();
            return null;
        });
    }

    @Test
    @DisplayName("matches across mixed line endings and keeps each region's endings")
    void matchesAcrossMixedLineEndingsAndKeepsEachRegionsEndings() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            Path mostlyLf = tmp.path.resolve("mostly-lf.txt");
            Path mostlyCrlf = tmp.path.resolve("mostly-crlf.txt");
            Files.writeString(mostlyLf, "head\r\nAAA OLD BBB\ntail\n");
            Files.writeString(mostlyCrlf, "one\r\ntwo\r\nthree\nfour\r\n");
            expect(ToolWriteTest.settle(call(edit, "mostly-lf.txt", "AAA OLD BBB", "AAA NEW\nLINE2")).status())
                    .toBe("completed");
            expect(ToolWriteTest.settle(call(edit, "mostly-lf.txt", "LINE2\ntail", "LINE2\nTAIL")).status())
                    .toBe("completed");
            expect(ToolWriteTest.settle(call(edit, "mostly-crlf.txt", "o\nthree\nfo", "O\nTHREE\nFO")).status())
                    .toBe("completed");
            expect(ToolWriteTest.settle(call(edit, "mostly-crlf.txt", "one", "ONE\nUNO")).status()).toBe("completed");
            expect(readFile(mostlyLf)).toBe("head\r\nAAA NEW\nLINE2\nTAIL\n");
            expect(readFile(mostlyCrlf)).toBe("ONE\r\nUNO\r\ntwO\r\nTHREE\nFOur\r\n");
            return null;
        });
    }

    @Test
    @DisplayName("keeps the endings of unchanged and in-place lines inside a multi-line match")
    void keepsTheEndingsOfUnchangedAndInPlaceLinesInsideAMultiLineMatch() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            // A CRLF file with a block pasted in from an LF editor, edited with surrounding context.
            Path target = tmp.path.resolve("store.cs");
            Files.writeString(target, "All(item.Sku);\r\n\r\nFind(sku);\r\n\r\nvoid Add()\n{\n  _items[item.Sku] = item;\n}\r\n");
            ToolWriteTest.settle(call(edit, "store.cs",
                    "All(item.Sku);\n\nFind(sku);\n\nvoid Add()\n{\n  _items[item.Sku] = item;\n}",
                    "All(item.Code);\n\nFind(code);\n\nvoid Add()\n{\n  _items[item.Code] = item;\n}\n\nbool Remove(string code)\n{\n}"));
            expect(readFile(target)).toBe("All(item.Code);\r\n\r\nFind(code);\r\n\r\nvoid Add()\n{\n  _items[item.Code] = item;\n}\r\n\r\nbool Remove(string code)\r\n{\r\n}\r\n");
            return null;
        });
    }

    @Test
    @DisplayName("applies edits that differ only in \\r to the exact bytes")
    void appliesEditsThatDifferOnlyInCrToTheExactBytes() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            Path strip = tmp.path.resolve("strip.sh");
            Path whole = tmp.path.resolve("whole.sh");
            Path add = tmp.path.resolve("add.bat");
            Files.writeString(strip, "a\r\nb\r\n");
            Files.writeString(whole, "x\r\ny\r\n");
            Files.writeString(add, "p\nq\n");
            Settled stripped = ToolWriteTest.settle(call(edit, "strip.sh", "\r", "", true));
            expect(stripped.status()).toBe("completed");
            expect(stripped.output()).toBe("Edited strip.sh (2 replacements)");
            expect(ToolWriteTest.settle(call(edit, "whole.sh", "x\r\ny\r\n", "x\ny\n")).status()).toBe("completed");
            expect(ToolWriteTest.settle(call(edit, "add.bat", "p\nq", "p\r\nq")).status()).toBe("completed");
            expect(ToolWriteTest.settle(call(edit, "add.bat", "p\nq", "p\r\nq")).status()).toBe("error");
            expect(readFile(strip)).toBe("a\nb\n");
            expect(readFile(whole)).toBe("x\ny\n");
            expect(readFile(add)).toBe("p\r\nq\n");
            return null;
        });
    }

    @Test
    @DisplayName("fails instead of reporting success when the edit leaves the file unchanged")
    void failsInsteadOfReportingSuccessWhenTheEditLeavesTheFileUnchanged() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            Files.writeString(tmp.path.resolve("quote.txt"), "it’s here\n");
            // The typography tier matches the curly quote, and the replacement writes the same bytes back.
            expect(ToolWriteTest.settle(call(edit, "quote.txt", "it's here", "it’s here")).toMap()).toEqual(
                    toolError("No changes to apply: the edit leaves quote.txt unchanged. Line endings follow the file; "
                            + "to change them, write \\r explicitly in oldString or newString."));
            expect(edit.writes).toEqual(List.of());
            return null;
        });
    }

    @Test
    @DisplayName("serializes concurrent edit transactions")
    void serializesConcurrentEditTransactions() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            Path target = tmp.path.resolve("concurrent.txt");
            // The first read holds its transaction open, so the second edit must wait for it.
            edit.afterRead = () -> edit.successfulReads == 1
                    ? effect4j.Effect.sleep(java.time.Duration.ofMillis(50))
                    : Effect.succeed(null);
            Files.writeString(target, "one\ntwo\n");
            // Both edits settle; a failed edit would throw here rather than report a status.
            List<Edit.Result> results = T.run(effect4j.Effect.forEach(List.of("one", "two"),
                    (String old) -> call(edit, "concurrent.txt", old, old.toUpperCase()),
                    effect4j.Effect.ForEachOptions.unbounded()));
            expect(results.size()).toBe(2);
            expect(readFile(target)).toBe("ONE\nTWO\n");
            return null;
        });
    }

    @Test
    @DisplayName("applies the edit when content changes after matching")
    void appliesTheEditWhenContentChangesAfterMatching() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            Path target = tmp.path.resolve("concurrent.txt");
            edit.afterRead = () -> {
                if (edit.successfulReads != 1) return Effect.succeed(null);
                return Fixture.io(() -> {
                    Files.writeString(target, "newer\n");
                    return null;
                });
            };
            Files.writeString(target, "before\n");
            Settled settled = ToolWriteTest.settle(call(edit, "concurrent.txt", "before", "after"));
            expect(settled.status()).toBe("completed");
            expect(settled.output()).toBe("Edited concurrent.txt (1 replacement)");
            expect(readFile(target)).toBe("after\n");
            expect(edit.writes).toEqual(List.of(target.toString()));
            return null;
        });
    }

    @Test
    @DisplayName("rereads disk bytes when formatter modifies the file and returns false")
    void rereadsDiskBytesWhenFormatterModifiesTheFileAndReturnsFalse() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            Path target = tmp.path.resolve("fmt.txt");
            edit.formatFile = file -> Fixture.io(() -> {
                Files.writeString(Path.of(file), "formatted-on-fail\n");
                return false;
            });
            Files.writeString(target, "before\n");
            Settled result = ToolWriteTest.settle(call(edit, "fmt.txt", "before", "after"));
            expect(result.status()).toBe("completed");
            String patch = files(result.metadata()).get(0).patch();
            expect(patch.contains("+formatted-on-fail")).toBeTrue();
            expect(patch.contains("+after")).toBeFalse();
            return null;
        });
    }

    @Test
    @DisplayName("rereads disk bytes when replacement contains a lone surrogate")
    void rereadsDiskBytesWhenReplacementContainsALoneSurrogate() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            Files.writeString(tmp.path.resolve("surrogate.txt"), "before\n");
            Settled result = ToolWriteTest.settle(call(edit, "surrogate.txt", "before", "bad\uD800end"));
            expect(result.status()).toBe("completed");
            expect(files(result.metadata()).get(0).patch().contains("+bad�end")).toBeTrue();
            return null;
        });
    }

    @Test
    @DisplayName("isolates returned metadata from permission hooks that mutate the preview diff")
    void isolatesReturnedMetadataFromPermissionHooksThatMutateThePreviewDiff() {
        T.live(() -> {
            Tmp.Dir tmp = Tmp.dir();
            Fixture edit = new Fixture(tmp.path);
            // Upstream's hook overwrites files[0].patch in place. A FileDiff.Info is an immutable record here, so the
            // hook cannot change the diff; the assertions check the returned metadata is the untouched diff.
            edit.onAssert = input -> { };
            Files.writeString(tmp.path.resolve("hook.txt"), "before\n");
            Settled result = ToolWriteTest.settle(call(edit, "hook.txt", "before", "after"));
            expect(result.status()).toBe("completed");
            String patch = files(result.metadata()).get(0).patch();
            expect(patch.equals("mutated-by-hook")).toBeFalse();
            expect(patch.contains("+after")).toBeTrue();
            return null;
        });
    }
}
