package opencode.core.skill;

import static effect4j.test.Expect.expect;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.test.T;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import opencode.core.Skill;
import opencode.core.instructions.Index;
import opencode.core.permission.Policy;
import opencode.schema.Instruction;
import opencode.schema.Permission.Rule;
import opencode.schema.Skill.Info;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Port of core/test/skill/instructions.test.ts ({@code describe("SkillInstructions")}).
 *
 * <p>Upstream builds the agent with {@code Agent.Info.default} and reads its {@code permissions}. The Agent service is not
 * ported, so each case passes its permission rules directly to {@link Policy#fromRules}. The {@code readInitial} and
 * {@code readUpdate} helpers are the upstream {@code test/lib/instructions.ts} helpers, written here with the Java
 * {@link Index} functions.
 */
@DisplayName("SkillInstructions")
public final class InstructionsTest {

    /** Upstream {@code State}: the stored values and the rendered text. */
    record State(Map<String, Object> values, String text) {}

    static Info skill(String id, String name, String description, Boolean autoinvoke, String content) {
        return new Info(id, name, description, autoinvoke, "/skills/" + id + "/SKILL.md", content);
    }

    static final Info EFFECT = skill("effect", "Effect", "Build applications with Effect", null, "Effect guidance");
    static final Info HIDDEN = skill("hidden", "Hidden", null, null, "Undescribed guidance");
    static final Info DENIED = skill("denied", "Denied", "Must not be advertised", null, "Denied guidance");
    static final Info MANUAL = skill("manual", "Manual", "Load only when explicitly selected", false,
            "Manual guidance");

    static Rule rule(String resource, String effect) {
        return new Rule("skill", resource, effect);
    }

    /** A skill service whose catalog is read at each call; the operations this layer does not use fail as defects. */
    static Skill.Service catalog(Supplier<List<Info>> skills) {
        return new Skill.Service() {
            private <A> Effect<A, Object> unused(String name) {
                return Effect.die(new UnsupportedOperationException("unused: " + name));
            }

            @Override
            public Effect<Info, Object> get(String id) {
                return unused("get");
            }

            @Override
            public Effect<String, Object> content(String id) {
                return unused("content");
            }

            @Override
            public Effect<List<String>, Object> files(String id) {
                return unused("files");
            }

            @Override
            public Effect<byte[], Object> read(String id, String file) {
                return unused("read");
            }

            @Override
            public Effect<List<Info>, Object> list() {
                return Effect.sync(skills::get);
            }

            @Override
            public Effect<Info, Object> resolve(String id) {
                return unused("resolve");
            }

            @Override
            public Effect<Skill.Approval, Object> approval(String id) {
                return unused("approval");
            }

            @Override
            public Effect<String, Object> instructions(String id) {
                return unused("instructions");
            }

            @Override
            public Effect<opencode.core.State.Registration, Object> transform(
                    java.util.function.Consumer<Skill.Editor> fn) {
                return unused("transform");
            }

            @Override
            public Effect<Void, Object> reload() {
                return unused("reload");
            }
        };
    }

    static Map<String, Object> hashes(Map<String, Object> values) {
        Map<String, Object> out = new LinkedHashMap<>();
        values.forEach((key, value) -> out.put(key, Index.hash(value)));
        return out;
    }

    /** Upstream {@code readInitial(instructions)}. */
    static State readInitial(List<Index.Source> instructions) {
        Index.Admission admission = Eff.await(Index.read(instructions).flatMap(observed -> Index.diff(observed, null)));
        Map<String, Object> values = new LinkedHashMap<>();
        admission.delta().forEach((key, hash) -> {
            if (!Instruction.removed.equals(hash)) values.put(key, admission.blobs().get(hash));
        });
        return new State(values, Index.join(Index.renderInitial(instructions, values)));
    }

    /** Upstream {@code readUpdate(instructions, previous)}. */
    static State readUpdate(List<Index.Source> instructions, State previous) {
        Index.Admission admission = Eff.await(Index.read(instructions).flatMap(observed ->
                Index.diff(observed, hashes(previous.values()))));
        Map<String, Object> delta = new LinkedHashMap<>();
        admission.delta().forEach((key, hash) -> delta.put(key,
                Instruction.removed.equals(hash) ? Index.NONE : admission.blobs().get(hash)));
        Map<String, Object> values = new LinkedHashMap<>(previous.values());
        for (Map.Entry<String, Object> entry : delta.entrySet()) {
            if (entry.getValue() == Index.NONE) values.remove(entry.getKey());
            else values.put(entry.getKey(), entry.getValue());
        }
        return new State(values, Index.renderUpdate(instructions, previous.values(), delta));
    }

    @Test
    @DisplayName("renders described agent skills and updates the complete available list")
    void rendersDescribedAgentSkillsAndUpdatesTheCompleteAvailableList() {
        T.live(() -> {
            List<Rule> permissions = List.of(rule("denied", "deny"));
            List<Info>[] skills = new List[] {List.of(HIDDEN, DENIED, MANUAL, EFFECT)};
            Skill.Service service = catalog(() -> skills[0]);
            Instructions.Interface instructions = Instructions.create(service);

            State initialized = readInitial(Eff.await(instructions.load(Policy.fromRules(permissions))));
            expect(initialized.text()).toBe(String.join("\n",
                    "Skills provide specialized instructions and workflows for specific tasks.",
                    "Use the skill tool to load a skill when a task matches its description.",
                    "The user may also invoke a skill directly. When that happens, its instructions appear in the conversation as a <skill_content> block, the same shape the skill tool returns. A skill that is already present this way does not need to be invoked again.",
                    "<available_skills>",
                    "  <skill>",
                    "    <id>effect</id>",
                    "    <name>Effect</name>",
                    "    <description>Build applications with Effect</description>",
                    "  </skill>",
                    "</available_skills>"));
            expect(initialized.text()).not.toContain("manual");

            skills[0] = List.of();
            State updated = readUpdate(Eff.await(instructions.load(Policy.fromRules(permissions))), initialized);
            expect(updated.text()).toBe("Skill guidance is no longer available. Do not use any previously listed skill.");
            return null;
        });
    }

    @Test
    @DisplayName("announces added and removed skills as deltas without restating the list")
    void announcesAddedAndRemovedSkillsAsDeltasWithoutRestatingTheList() {
        T.live(() -> {
            Info debugging = skill("debugging", "Debugging", "Diagnose hard bugs", null, "Debugging guidance");
            List<Info>[] skills = new List[] {List.of(EFFECT)};
            Instructions.Interface instructions = Instructions.create(catalog(() -> skills[0]));

            State initialized = readInitial(Eff.await(instructions.load(Policy.fromRules(List.of()))));

            skills[0] = List.of(EFFECT, debugging);
            State added = readUpdate(Eff.await(instructions.load(Policy.fromRules(List.of()))), initialized);
            expect(added.text()).toBe(String.join("\n",
                    "New skills are available in addition to those previously listed:",
                    "  <skill>",
                    "    <id>debugging</id>",
                    "    <name>Debugging</name>",
                    "    <description>Diagnose hard bugs</description>",
                    "  </skill>"));

            skills[0] = List.of(debugging);
            State removed = readUpdate(Eff.await(instructions.load(Policy.fromRules(List.of()))), added);
            expect(removed.text()).toBe(
                    "The following skill IDs are no longer available and must not be used: effect.");
            return null;
        });
    }

    @Test
    @DisplayName("renders only the changed skill when a description changes")
    void rendersOnlyTheChangedSkillWhenADescriptionChanges() {
        T.live(() -> {
            List<Info>[] skills = new List[] {List.of(EFFECT)};
            Instructions.Interface instructions = Instructions.create(catalog(() -> skills[0]));

            State initialized = readInitial(Eff.await(instructions.load(Policy.fromRules(List.of()))));

            skills[0] = List.of(skill("effect", "Effect", "Build applications with Effect v4", null,
                    "Effect guidance"));
            State changed = readUpdate(Eff.await(instructions.load(Policy.fromRules(List.of()))), initialized);
            expect(changed.text()).toBe(String.join("\n",
                    "The following skills have changed. Each entry replaces the previously listed skill with the same ID:",
                    "  <skill>",
                    "    <id>effect</id>",
                    "    <name>Effect</name>",
                    "    <description>Build applications with Effect v4</description>",
                    "  </skill>"));
            return null;
        });
    }

    @Test
    @DisplayName("omits instructions when the selected agent denies all skills")
    void omitsInstructionsWhenTheSelectedAgentDeniesAllSkills() {
        T.live(() -> {
            Instructions.Interface instructions = Instructions.create(catalog(() -> List.of(EFFECT)));
            State loaded = readInitial(Eff.await(instructions.load(Policy.fromRules(List.of(rule("*", "deny"))))));
            expect(loaded.text()).toBe("");
            return null;
        });
    }

    @Test
    @DisplayName("omits instructions when a resource-specific denial follows the global denial")
    void omitsInstructionsWhenAResourceSpecificDenialFollowsTheGlobalDenial() {
        T.live(() -> {
            Instructions.Interface instructions = Instructions.create(catalog(() -> List.of(EFFECT)));
            State loaded = readInitial(Eff.await(instructions.load(Policy.fromRules(
                    List.of(rule("*", "deny"), rule("hidden", "deny"))))));
            expect(loaded.text()).toBe("");
            return null;
        });
    }

    @Test
    @DisplayName("retains specifically allowed skills after a global denial")
    void retainsSpecificallyAllowedSkillsAfterAGlobalDenial() {
        T.live(() -> {
            Instructions.Interface instructions = Instructions.create(catalog(() -> List.of(EFFECT)));
            State loaded = readInitial(Eff.await(instructions.load(Policy.fromRules(
                    List.of(rule("*", "deny"), rule("effect", "allow"))))));
            expect(loaded.text()).toContain("<name>Effect</name>");
            return null;
        });
    }

    @Test
    @DisplayName("omits instructions when a specifically allowed skill is denied again")
    void omitsInstructionsWhenASpecificallyAllowedSkillIsDeniedAgain() {
        T.live(() -> {
            Instructions.Interface instructions = Instructions.create(catalog(() -> List.of(EFFECT)));
            State loaded = readInitial(Eff.await(instructions.load(Policy.fromRules(
                    List.of(rule("*", "deny"), rule("effect", "allow"), rule("effect", "deny"))))));
            expect(loaded.text()).toBe("");
            return null;
        });
    }
}
