package opencode.core.instructions;

import effect4j.Effect;
import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Port of core/src/instructions/agent.ts (namespace {@code AgentInstructions}). One instruction source for the selected
 * agent: both texts are stored with the value, so the unselected text can still be sent after the agent is edited or
 * removed.
 */
public final class Agent {
  private Agent() {}

  /** Upstream {@code Selected}: the agent's id and the three texts that can be sent for it. */
  public record Selected(String id, String active, String inactive, String changed) {}

  /** Upstream {@code Selected} schema (a Struct, decoded through {@code .as} into the record). */
  private static final Schema<Selected> SELECTED = Schema.struct(
              "id", Schema.string(),
              "active", Schema.string(),
              "inactive", Schema.string(),
              "changed", Schema.string())
      .as(r -> new Selected(r.str("id"), r.str("active"), r.str("inactive"), r.str("changed")));

  private static final String KEY = "core/agent";

  /** Upstream {@code codec = Schema.toCodecJson(Selected)}. */
  private static final Schema<Selected> CODEC = Schema.toCodecJson(SELECTED);

  /**
   * Upstream {@code make(agent)}: one key for every agent, so switching between two agents with instructions is one
   * update.
   */
  public static List<Index.Source> make(Rec agent) {
    return Index.make(new Index.Source.Definition<Selected>(
        KEY,
        CODEC,
        Effect.<Object, Object>succeed(selectedOrRemoved(agent)),
        new Index.Source.Render<Selected>(
            current -> current.active(),
            (previous, current) -> {
              if (!previous.id().equals(current.id())) {
                return previous.inactive() + "\n\n" + current.active();
              }
              if (previous.active().equals(current.active())) return null;
              return current.changed();
            },
            previous -> previous.inactive())));
  }

  /** Upstream {@code selected(agent) ?? Instructions.removed}. */
  private static Object selectedOrRemoved(Rec agent) {
    Optional<Selected> s = selected(agent);
    return s.isPresent() ? s.get() : Index.removed;
  }

  /** Upstream {@code selected(agent)}: undefined when the agent has no instructions. */
  static Optional<Selected> selected(Rec agent) {
    Object instructions = agent.get("instructions");
    if (instructions == null || "".equals(instructions)) return Optional.empty();
    String id = agent.str("id");
    if (instructions instanceof Map<?, ?> m) {
      return Optional.of(new Selected(
          id,
          String.valueOf(m.get("selected")),
          String.valueOf(m.get("unselected")),
          String.valueOf(m.get("selected"))));
    }
    // A plugin's text often doesn't name its agent, so both texts do: models only reliably drop the right instructions
    // on leaving when they were introduced under the agent's name. The leave note says what still applies, or models
    // also drop constraints the user added while the agent was selected.
    String name = agent.str("name");
    String text = String.valueOf(instructions);
    return Optional.of(new Selected(
        id,
        "You are the " + name + " agent. Follow these instructions while you are the " + name + " agent:\n\n" + text,
        "You are no longer the " + name + " agent. Stop following the instructions you were given as the " + name
            + " agent. Keep following anything the user asked for.",
        "Your instructions as the " + name + " agent changed. These replace the previous ones:\n\n" + text));
  }
}
