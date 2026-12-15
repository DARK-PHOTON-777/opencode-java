package opencode.core;

import java.util.List;
import opencode.schema.Permission.Rule;

/**
 * Narrow stand-in for the agent fields the permission engine reads, with the defaults of upstream
 * {@code schema/src/agent.ts} ({@code Agent.Info.default}). Upstream's {@code Agent.defaultID} is {@link #DEFAULT_ID}.
 *
 * <p>The upstream default rules are the blanket allow and the environment-file rules only; upstream has no default
 * edit or shell rules, so {@link #defaultFor} carries exactly those four.
 */
public record AgentInfo(String id, String name, String mode, boolean hidden, List<Rule> permissions) {

    /** Upstream {@code Agent.defaultID}: the primary agent a Session without an agent falls back to. */
    public static final String DEFAULT_ID = "build";

    /** Upstream {@code Agent.Info.default(id)}: a visible primary agent with the default permission rules. */
    public static AgentInfo defaultFor(String id) {
        return new AgentInfo(id, id, "primary", false, List.of(
                new Rule("*", "*", "allow"),
                new Rule("read", "*.env", "ask"),
                new Rule("read", "*.env.*", "ask"),
                new Rule("read", "*.env.example", "allow")));
    }
}
