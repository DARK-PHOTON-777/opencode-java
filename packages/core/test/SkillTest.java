package opencode.core;

import static effect4j.test.Expect.expect;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.Tagged;
import effect4j.test.T;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import opencode.core.Skill.Editor;
import opencode.core.Skill.Registry;
import opencode.core.State;
import opencode.schema.Skill.Info;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

/**
 * Port of core/test/skill.test.ts. The upstream {@code describe("Skill.parseAddress")}, {@code describe("Skill.parseFilePath")}
 * and {@code describe("Skill")} are flat here; titles are verbatim.
 *
 * <p>The organization-policy, configuration and agent cases are {@code @Disabled}: they drive the Config, policy plugin,
 * Bus and Agent services, which are not ported. Their bodies are empty.
 */
@DisplayName("Skill")
public final class SkillTest {

    static Info info(String id, String description) {
        return new Info(id, id, description, null, "/skills/" + id + "/SKILL.md", "# " + id);
    }

    static String file(String value) {
        String parsed = Skill.parseFilePath(value);
        if (parsed == null) throw new AssertionError("unsafe test path: " + value);
        return parsed;
    }

    /** {@code editor.add(info)} with no files and no origin. */
    static void add(Editor editor, Info skill) {
        editor.add(skill, Map.of(), null);
    }

    /** A lazy effect that records its name when it runs (upstream {@code load}). */
    static <A> Effect<A, Object> load(List<String> loaded, String name, A value) {
        return Effect.sync(() -> {
            loaded.add(name);
            return value;
        });
    }

    @Test
    @DisplayName("parses skill:// paths into an ID, a file and the canonical URI")
    void parsesSkillPathsIntoAnIdAFileAndTheCanonicalUri() {
        Skill.Address address = Skill.parseAddress("skill://docs:pdf/references/FORMS.md");
        expect(address.id()).toBe("docs:pdf");
        expect(address.file()).toBe("references/FORMS.md");
        expect(address.uri()).toBe("skill://docs:pdf/references/FORMS.md");
        expect(Skill.parseAddress("skill://docs:pdf/references/").uri()).toBe("skill://docs:pdf/references");
        expect(Skill.parseAddress("skill://docs:pdf/").uri()).toBe("skill://docs:pdf");
        Skill.Address folder = Skill.parseAddress("skill://docs:pdf");
        expect(folder.file()).toBeUndefined();
        expect(folder.uri()).toBe("skill://docs:pdf");
    }

    @Test
    @DisplayName("refuses anything that isn't a safe skill:// path")
    void refusesAnythingThatIsntASafeSkillPath() {
        for (String value : List.of(
                "/skills/pdf/SKILL.md",
                "skill://",
                "skill://../x",
                "skill://pdf/../secret",
                "skill://pdf/a\\b")) {
            expect(Skill.parseAddress(value)).toBeUndefined();
        }
    }

    @Test
    @DisplayName("accepts paths inside a skill's folder and nothing else")
    void acceptsPathsInsideASkillsFolderAndNothingElse() {
        expect(Skill.parseFilePath("references/FORMS.md")).toBe("references/FORMS.md");
        for (String value : List.of(
                "",
                ".",
                "../secret",
                "a/../../b",
                "%2e%2e/x",
                "a#b",
                "a?b",
                "/etc/passwd",
                "C:\\x",
                "https://x/y",
                "a\\b")) {
            expect(Skill.parseFilePath(value)).toBeUndefined();
        }
    }

    @Test
    @Disabled("needs: packages/core/src/config/integration.ts, packages/core/src/config/plugin/policy.ts, "
            + "packages/core/test/fixture/policy.ts, packages/core/src/bus.ts")
    @DisplayName("hides and refuses denied skills while organization policy overrides local allows")
    void hidesAndRefusesDeniedSkillsWhileOrganizationPolicyOverridesLocalAllows() {
        // Upstream drives the organization policy through Config and the policy plugin; not ported.
    }

    @Test
    @Disabled("needs: packages/core/src/config/plugin/policy.ts, packages/core/test/fixture/policy.ts, "
            + "packages/core/src/bus.ts")
    @DisplayName("applies configuration precedence to skills without changing their registered values")
    void appliesConfigurationPrecedenceToSkillsWithoutChangingTheirRegisteredValues() {
        // Upstream drives configuration precedence through Config and the policy plugin; not ported.
    }

    @Test
    @Disabled("needs: packages/core/src/config/integration.ts, packages/core/test/fixture/policy.ts, "
            + "packages/core/src/bus.ts")
    @DisplayName("publishes catalog updates when organization policy changes")
    void publishesCatalogUpdatesWhenOrganizationPolicyChanges() {
        // Upstream publishes through the Bus and the policy plugin; not ported.
    }

    @Test
    @DisplayName("reads the current editor entry by ID")
    void readsTheCurrentEditorEntryByID() {
        T.live(() -> {
            Registry skill = new Registry();
            Eff.await(skill.transform(editor -> add(editor, info("review", "Initial"))));
            Eff.await(skill.transform(editor -> {
                expect(editor.get("review")).toBe(editor.list().get(0));
                expect(editor.get("missing")).toBeUndefined();
                editor.update("review", value -> value.description = "Updated");
                expect(editor.get("review").description).toBe("Updated");
                editor.remove("review");
                expect(editor.get("review")).toBeUndefined();
            }));

            expect(Eff.await(skill.list())).toEqual(List.of());
            return null;
        });
    }

    @Test
    @DisplayName("registers values with last-write-wins precedence")
    void registersValuesWithLastWriteWinsPrecedence() {
        T.live(() -> {
            Registry skill = new Registry();
            Eff.await(skill.transform(editor -> {
                add(editor, info("review", "First"));
                add(editor, info("deploy", "Deploy"));
                add(editor, info("review", "Second"));
                expect(editor.list().stream().map(item -> item.id).toList())
                        .toEqual(List.of("review", "deploy"));
            }));

            expect(Eff.await(skill.list())).toEqual(List.of(info("review", "Second"), info("deploy", "Deploy")));
            expect(Eff.await(skill.get("review"))).toEqual(info("review", "Second"));
            expect(Eff.await(skill.get("missing"))).toBeUndefined();
            return null;
        });
    }

    @Test
    @DisplayName("updates and removes registered values")
    void updatesAndRemovesRegisteredValues() {
        T.live(() -> {
            Registry skill = new Registry();
            Eff.await(skill.transform(editor -> {
                add(editor, info("review", "Initial"));
                editor.update("review", value -> {
                    value.description = "Updated";
                    value.id = "ignored";
                });
                editor.update("missing", value -> {
                    throw new AssertionError("unreachable");
                });
                add(editor, info("deploy", "Deploy"));
                editor.remove("deploy");
            }));

            expect(Eff.await(skill.list())).toEqual(List.of(info("review", "Updated")));
            return null;
        });
    }

    @Test
    @DisplayName("restores earlier values when an updating transform is disposed")
    void restoresEarlierValuesWhenAnUpdatingTransformIsDisposed() {
        T.live(() -> {
            Registry skill = new Registry();
            Info original = info("review", "Initial");
            Eff.await(skill.transform(editor -> add(editor, original)));
            State.Registration updated = Eff.await(skill.transform(editor ->
                    editor.update("review", value -> value.description = "Updated")));

            expect(Eff.await(skill.list()).get(0).description()).toBe("Updated");
            Eff.await(updated.dispose());
            expect(Eff.await(skill.list()).get(0).description()).toBe("Initial");
            expect(original.description()).toBe("Initial");
            return null;
        });
    }

    @Test
    @DisplayName("publishes updates after committed values are visible")
    void publishesUpdatesAfterCommittedValuesAreVisible() {
        T.live(() -> {
            List<List<Info>> seen = new ArrayList<>();
            Registry[] holder = new Registry[1];
            // The Runnable stands in for the bus listener: it reads the catalog when the update is published.
            holder[0] = new Registry(() -> seen.add(T.run(holder[0].list())));
            Registry skill = holder[0];

            Eff.await(skill.transform(editor -> add(editor, info("review", "Visible"))));
            expect(seen.get(seen.size() - 1)).toEqual(List.of(info("review", "Visible")));
            return null;
        });
    }

    @Test
    @DisplayName("lists a lazy skill with empty content and loads only what is asked for")
    void listsALazySkillWithEmptyContentAndLoadsOnlyWhatIsAskedFor() {
        T.live(() -> {
            Registry skill = new Registry();
            List<String> loaded = new ArrayList<>();
            Eff.await(skill.transform(editor -> editor.addLazy(
                    info("remote", "Remote"),
                    load(loaded, "SKILL.md", "# remote"),
                    Map.of(
                            "references/a.md", load(loaded, "references/a.md", "A"),
                            "references/b.md", "B"),
                    null)));
            String id = "remote";

            expect(Eff.await(skill.list()).stream().map(Info::content).toList()).toEqual(List.of(""));
            expect(Eff.await(skill.files(id))).toEqual(List.of("references/a.md", "references/b.md"));
            expect(loaded).toEqual(List.of());
            expect(Eff.await(skill.content(id))).toBe("# remote");
            expect(new String(Eff.await(skill.read(id, file("references/a.md"))), StandardCharsets.UTF_8)).toBe("A");
            expect(loaded).toEqual(List.of("SKILL.md", "references/a.md"));
            return null;
        });
    }

    @Test
    @DisplayName("drops file names that aren't safe paths when a skill is added")
    void dropsFileNamesThatArentSafePathsWhenASkillIsAdded() {
        T.live(() -> {
            Registry skill = new Registry();
            Info bundle = new Info("bundle", "bundle", "Bundle", null, Skill.uri("bundle", "SKILL.md"), "# bundle");
            Eff.await(skill.transform(editor -> editor.add(bundle, Map.of(
                    "references/a.md", "A",
                    "../secret", "no",
                    "/etc/passwd", "no",
                    "a?b", "no"), null)));
            expect(Eff.await(skill.files("bundle"))).toEqual(List.of("references/a.md"));
            return null;
        });
    }

    @Test
    @DisplayName("uses content a plugin sets on a lazy skill instead of loading it")
    void usesContentAPluginSetsOnALazySkillInsteadOfLoadingIt() {
        T.live(() -> {
            Registry skill = new Registry();
            Eff.await(skill.transform(editor -> {
                editor.addLazy(info("remote", "Remote"), Effect.<String, Object>die(new AssertionError("loaded")),
                        Map.of(), null);
                editor.update("remote", draft -> draft.content = "# Set by a plugin");
            }));
            expect(Eff.await(skill.content("remote"))).toBe("# Set by a plugin");
            return null;
        });
    }

    @Test
    @Disabled("needs: packages/core/src/agent.ts (Agent.Service is not ported)")
    @DisplayName("filters values by agent permissions")
    void filtersValuesByAgentPermissions() {
        // Upstream reads the reviewer agent through Agent.Service; not ported.
    }

    @Test
    @DisplayName("stores virtual skill files, notifies when they change, and prepares skill:// output without disk scans")
    void storesVirtualSkillFilesNotifiesWhenTheyChangeAndPreparesSkillOutputWithoutDiskScans() {
        T.live(() -> {
            boolean[] listening = {false};
            int[] updates = {0};
            Registry skill = new Registry(() -> {
                if (listening[0]) updates[0]++;
            });
            Info virtual = new Info("review", "review", "Review", null, Skill.uri("review", "SKILL.md"), "# review");
            // The files a transform adds are read when the transform runs, so reload sees the replaced map.
            List<Map<String, Object>> extra = new ArrayList<>();
            extra.add(Map.of(
                    "SKILL.md", "ignored",
                    "references/b.md", "B",
                    "references/a.md", "A"));
            Eff.await(skill.transform(editor -> {
                editor.add(virtual, extra.get(0), null);
                editor.update("review", draft -> draft.description = "Updated");
            }));

            List<String> listed = Eff.await(skill.files("review"));
            expect(listed).toEqual(List.of("references/a.md", "references/b.md"));
            expect(new String(Eff.await(skill.read("review", file("references/a.md"))), StandardCharsets.UTF_8))
                    .toBe("A");
            Exit<byte[], Object> missing = T.exit(skill.read("review", file("missing.md")));
            expect(((Tagged) ((Exit.Failure<byte[], Object>) missing).error())._tag())
                    .toBe("Skill.FileNotFoundError");

            Skill.Scanner unexpectedScan = (pattern, options) ->
                    Effect.<List<String>, Object>die(new AssertionError("unexpected disk scan"));
            Skill.Prepared prepared = Eff.await(Skill.prepare(unexpectedScan, virtual, listed));
            expect(prepared).toEqual(new Skill.Prepared("skill://review", Skill.toModelOutput(virtual,
                    List.of("skill://review/references/a.md", "skill://review/references/b.md"))));

            listening[0] = true;
            extra.set(0, Map.of("references/a.md", "Changed"));
            Eff.await(skill.reload());
            expect(updates[0]).toBe(1);

            Eff.await(skill.transform(editor -> editor.remove("review")));
            expect(Eff.await(skill.files("review"))).toBeUndefined();
            return null;
        });
    }
}
