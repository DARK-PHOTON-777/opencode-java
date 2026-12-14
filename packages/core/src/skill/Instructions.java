package opencode.core.skill;

import effect4j.Effect;
import effect4j.Schema;
import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import opencode.core.Skill;
import opencode.core.instructions.Index;
import opencode.core.permission.Policy;

/**
 * Port of core/src/skill/instructions.ts (namespace {@code SkillInstructions}). The skill guidance instruction source:
 * the described, auto-invocable skills the policy does not deny, listed as a keyed list.
 *
 * <p>Upstream's {@code Layer}/{@code node} wiring is not ported; {@link #create} takes the {@link Skill.Service} directly.
 * The {@code Instructions.make} call is {@link Index#make}, and {@code Instructions.List} is {@code List<Index.Source>}.
 */
public final class Instructions {
    private Instructions() {}

    /** The instruction key upstream uses for the skill guidance. */
    public static final String KEY = "core/skill-guidance";

    /** Upstream {@code Summary}: what the guidance lists for each skill. */
    public record Summary(String id, String name, String description) {}

    private static final Schema<Summary> SUMMARY = Schema.struct(
                    "id", Schema.string(),
                    "name", Schema.string(),
                    "description", Schema.string())
            .as(r -> new Summary(r.str("id"), r.str("name"), r.str("description")));

    private static final Collator COLLATOR = Collator.getInstance(Locale.ROOT);

    private static List<String> entries(List<Summary> skills) {
        List<String> lines = new ArrayList<>();
        for (Summary skill : skills) {
            lines.add("  <skill>");
            lines.add("    <id>" + skill.id() + "</id>");
            lines.add("    <name>" + skill.name() + "</name>");
            lines.add("    <description>" + skill.description() + "</description>");
            lines.add("  </skill>");
        }
        return lines;
    }

    private static String render(List<Summary> skills) {
        List<String> lines = new ArrayList<>(List.of(
                "Skills provide specialized instructions and workflows for specific tasks.",
                "Use the skill tool to load a skill when a task matches its description.",
                "The user may also invoke a skill directly. When that happens, its instructions appear in the conversation as a <skill_content> block, the same shape the skill tool returns. A skill that is already present this way does not need to be invoked again."));
        if (skills.isEmpty()) {
            lines.add("No skills are currently available.");
        } else {
            lines.add("<available_skills>");
            lines.addAll(entries(skills));
            lines.add("</available_skills>");
        }
        return String.join("\n", lines);
    }

    /** Upstream {@code update}: the keyed list delta, or the whole list when nothing differs. */
    private static final java.util.function.BiFunction<List<Summary>, List<Summary>, String> UPDATE =
            Index.listUpdate(new Index.ListUpdate<Summary>(
                    Summary::id,
                    (before, after) -> !before.name().equals(after.name())
                            || !before.description().equals(after.description()),
                    Instructions::entries,
                    Instructions::render,
                    new Index.ListUpdate.Text(
                            "The available skills have changed. This list supersedes the previous available skills list.",
                            "New skills are available in addition to those previously listed:",
                            "The following skills have changed. Each entry replaces the previously listed skill with the same ID:",
                            ids -> "The following skill IDs are no longer available and must not be used: " + ids + ".")));

    /** Upstream {@code Interface}: lists the skills the given policy does not deny. */
    public interface Interface {
        /** Callers pass the session's effective permission policy. */
        Effect<List<Index.Source>, Object> load(Policy.Value policy);
    }

    /** Upstream {@code Service} implementation over a skill service (the layer wiring is not ported). */
    public static Interface create(Skill.Service skills) {
        return policy -> skills.list().map(all -> {
            List<Summary> available = Skill.available(all, policy).stream()
                    .filter(skill -> skill.description() != null && !Boolean.FALSE.equals(skill.autoinvoke()))
                    .map(skill -> new Summary(skill.id(), skill.name(), skill.description()))
                    .sorted((a, b) -> COLLATOR.compare(a.id(), b.id()))
                    .toList();
            Object read = available.isEmpty() ? Index.removed : available;
            return Index.make(new Index.Source.Definition<List<Summary>>(
                    KEY,
                    Schema.toCodecJson(Schema.array(SUMMARY)),
                    Effect.<Object, Object>succeed(read),
                    new Index.Source.Render<List<Summary>>(
                            Instructions::render,
                            UPDATE,
                            previous -> "Skill guidance is no longer available. Do not use any previously listed skill.")));
        });
    }
}
