package opencode.core.permission;

import effect4j.Schema;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import opencode.core.util.Wildcard;
import opencode.schema.Machine;
import opencode.schema.Permission.Rule;
import opencode.schema.Workspace;

/**
 * Port of core/src/permission/policy.ts (namespace {@code PermissionPolicy}).
 *
 * <p>The TypeScript union type {@code Policy} is {@link Value} here, because a nested type cannot share the name of its
 * enclosing file class. Effects are the strings {@code "allow"}, {@code "deny"} and {@code "ask"}.
 */
public final class Policy {
    private Policy() {}

    /** Actions whose resources are file paths. */
    public static final List<String> pathActions = List.of("external_directory", "read", "edit");

    /**
     * Actions only an allow rule naming them grants, such as one saved by "Allow always". A blanket allow, like
     * {@code "permission": "allow"}, asks for them instead; a deny or ask by any pattern still applies.
     */
    public static final List<String> explicitActions = List.of("artifact_publish");

    /**
     * Whether unprefixed and {@code local:} file paths in the current Location ignore case by default
     * ({@code caseInsensitive}), and whether file paths on a paired machine ignore case by default when known from its
     * worker's hello ({@code machineCaseInsensitive}). A null field is an unset (undefined) option.
     */
    public record EvaluateOptions(Boolean caseInsensitive, Function<String, Boolean> machineCaseInsensitive) {}

    /**
     * Composable permission policy separating two distinct semantics:
     * <ul>
     *   <li>{@link Override}: ordered last-match-wins layers (defaults, agent, session)</li>
     *   <li>{@link Fallback}: ask-settling layers (e.g. saved approvals), never overrides {@code deny} or {@code allow}</li>
     * </ul>
     */
    public sealed interface Value permits Value.Rules, Value.Override, Value.Fallback {
        /** {@code { _tag: "rules", rules }}. */
        record Rules(List<Rule> rules) implements Value {}

        /** {@code { _tag: "override", base, next }}. */
        record Override(Value base, List<Rule> next) implements Value {}

        /** {@code { _tag: "fallback", base, secondary }}. */
        record Fallback(Value base, Value secondary) implements Value {}
    }

    public static final Value empty = new Value.Rules(List.of());

    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase().startsWith("windows");
    private static final boolean DARWIN = System.getProperty("os.name", "").toLowerCase().startsWith("mac");
    private static final Pattern WINDOWS_REST = Pattern.compile("^(?:[A-Za-z]:[\\\\/]|//|\\\\\\\\)");
    private static final Pattern MACHINE_REST = Pattern.compile("^(?:/(?!/)|~|[A-Za-z]:[\\\\/]|\\\\|\\*$)");
    private static final Pattern UNIVERSAL = Pattern.compile("^\\*+(?: \\*)?$");

    /** macOS and Windows volumes ignore case by default, so {@code .OPENCODE/x} opens {@code .opencode/x}. */
    public static boolean ignoresCase(String action, String resource, EvaluateOptions options) {
        if (!pathActions.contains(action)) return WINDOWS;
        if (resource != null) {
            // Windows paths ignore case on any host: local server paths (`C:/...`, `//server/...`, `\\server\...`),
            // machine/local-prefixed paths (`win:C:/...`, `win:\\server\...`, `win://server/...`, `local:C:/...`), and `wrk_...:C:/...`.
            if (WINDOWS_REST.matcher(resource).find()) return true;
            int colon = resource.indexOf(':');
            if (colon > 1) {
                String prefix = resource.substring(0, colon);
                String rest = resource.substring(colon + 1);
                if ((prefix.equals("local") || isMachineName(prefix) || isWorkspaceID(prefix))
                        && WINDOWS_REST.matcher(rest).find()) return true;
                // POSIX workspace sandboxes (`wrk_...:/...`, after WINDOWS_REST handled `wrk_...:C:/...`) are case-sensitive on every host.
                if (isWorkspaceID(prefix)) return false;
                if (isMachineName(prefix) && MACHINE_REST.matcher(rest).find()) {
                    Boolean fromMachine = options != null && options.machineCaseInsensitive() != null
                            ? options.machineCaseInsensitive().apply(prefix)
                            : null;
                    if (fromMachine != null) return fromMachine;
                    if (options != null && options.caseInsensitive() != null) return options.caseInsensitive();
                    return DARWIN || WINDOWS;
                }
            }
        }
        if (options != null && options.caseInsensitive() != null) return options.caseInsensitive();
        return DARWIN || WINDOWS;
    }

    private static boolean isMachineName(String value) {
        return Schema.is(Machine.Name, value);
    }

    private static boolean isWorkspaceID(String value) {
        return Schema.is(Workspace.ID, value);
    }

    /**
     * True when {@code pattern} matches every possible string under {@code Wildcard.match}: one or more {@code *},
     * optionally followed by trailing {@code " *"} (which compiles to {@code "( .*)?"}).
     */
    public static boolean isUniversalPattern(String pattern) {
        return UNIVERSAL.matcher(pattern).matches();
    }

    private static boolean matchesAction(Rule rule, String action) {
        if (rule.effect().equals("allow") && !rule.action().equals(action) && explicitActions.contains(action)) return false;
        return Wildcard.match(action, rule.action());
    }

    @SafeVarargs
    public static Value fromRules(List<Rule>... rulesets) {
        return new Value.Rules(flatten(rulesets));
    }

    /** Last-match-wins layer on top of {@code base}. */
    @SafeVarargs
    public static Value override(Value base, List<Rule>... rulesets) {
        List<Rule> next = flatten(rulesets);
        if (next.isEmpty()) return base;
        if (base instanceof Value.Rules rules) return new Value.Rules(concat(rules.rules(), next));
        return new Value.Override(base, next);
    }

    /** Settles {@code ask} results using {@code secondary}; {@code deny} and {@code allow} from {@code base} are preserved unchanged. */
    public static Value fallback(Value base, Value secondary) {
        if (isEmpty(base)) return secondary;
        if (isEmpty(secondary)) return base;
        return new Value.Fallback(base, secondary);
    }

    private static boolean isEmpty(Value policy) {
        return policy instanceof Value.Rules rules && rules.rules().isEmpty();
    }

    private static Rule matchLast(List<Rule> rules, String action, String resource, EvaluateOptions options) {
        boolean ignoreCase = ignoresCase(action, resource, options);
        for (int i = rules.size() - 1; i >= 0; i--) {
            Rule rule = rules.get(i);
            if (matchesAction(rule, action) && Wildcard.match(resource, rule.resource(), ignoreCase)) return rule;
        }
        return null;
    }

    private static Rule evaluateRule(Value policy, String action, String resource, EvaluateOptions options) {
        return switch (policy) {
            case Value.Rules rules -> matchLast(rules.rules(), action, resource, options);
            case Value.Override override -> {
                Rule matched = matchLast(override.next(), action, resource, options);
                yield matched != null ? matched : evaluateRule(override.base(), action, resource, options);
            }
            case Value.Fallback fallback -> {
                Rule primary = evaluateRule(fallback.base(), action, resource, options);
                if (primary != null && !primary.effect().equals("ask")) yield primary;
                Rule secondary = evaluateRule(fallback.secondary(), action, resource, options);
                yield secondary != null ? secondary : primary;
            }
        };
    }

    public static Rule evaluate(Value policy, String action, String resource, EvaluateOptions options) {
        Rule rule = evaluateRule(policy, action, resource, options);
        return rule != null ? rule : new Rule(action, "*", "ask");
    }

    /** Combines resource evaluations under the effect lattice ({@code deny > ask > allow}). */
    public static String evaluateAll(Value policy, String action, List<String> resources, EvaluateOptions options) {
        List<String> effects = resources.stream().map(resource -> evaluate(policy, action, resource, options).effect()).toList();
        if (effects.contains("deny")) return "deny";
        if (effects.contains("ask")) return "ask";
        return "allow";
    }

    private static Set<String> foldReachable(Set<String> initial, List<Rule> rules, String action) {
        Set<String> reachable = new LinkedHashSet<>(initial);
        for (Rule rule : rules) {
            if (!matchesAction(rule, action)) continue;
            if (isUniversalPattern(rule.resource())) {
                reachable.clear();
                reachable.add(rule.effect());
                continue;
            }
            reachable.add(rule.effect());
        }
        return reachable;
    }

    /**
     * Sound over-approximation of effects {@code evaluate(policy, action, r)} can return for any resource {@code r}.
     * Every concrete {@link #evaluate} outcome is guaranteed to be a member of the returned set.
     */
    public static Set<String> reachableEffects(Value policy, String action) {
        return switch (policy) {
            case Value.Rules rules -> foldReachable(Set.of("ask"), rules.rules(), action);
            case Value.Override override -> foldReachable(reachableEffects(override.base(), action), override.next(), action);
            case Value.Fallback fallback -> {
                Set<String> base = reachableEffects(fallback.base(), action);
                if (!base.contains("ask")) yield base;
                Set<String> result = new LinkedHashSet<>(base);
                result.remove("ask");
                result.addAll(reachableEffects(fallback.secondary(), action));
                yield result;
            }
        };
    }

    /**
     * Sound whole-action denial check: true only when every resource for {@code action} is guaranteed {@code deny}.
     * Narrow denies never undo a blanket deny and never wholly deny an otherwise reachable action.
     */
    public static boolean isActionDenied(Value policy, String action) {
        Set<String> effects = reachableEffects(policy, action);
        return effects.size() == 1 && effects.contains("deny");
    }

    /** Sound check for whether any resource of {@code action} can evaluate to {@code deny}. */
    public static boolean hasDeny(Value policy, String action) {
        return reachableEffects(policy, action).contains("deny");
    }

    /**
     * Diagnostic list of rules matching {@code action} for error reporting ({@code BlockedError.rules}). For
     * {@link Value.Fallback}, lower-precedence {@code secondary} rules appear before {@code base} (and are omitted when
     * {@code base} cannot ask); a general fallback cannot be losslessly flattened into a last-match-wins ruleset.
     */
    public static List<Rule> relevant(Value policy, String action) {
        return switch (policy) {
            case Value.Rules rules -> rules.rules().stream().filter(rule -> matchesAction(rule, action)).toList();
            case Value.Override override -> concat(
                    relevant(override.base(), action),
                    override.next().stream().filter(rule -> matchesAction(rule, action)).toList());
            case Value.Fallback fallback -> {
                List<Rule> base = relevant(fallback.base(), action);
                if (!reachableEffects(fallback.base(), action).contains("ask")) yield base;
                yield concat(relevant(fallback.secondary(), action), base);
            }
        };
    }

    private static List<Rule> liveScoped(List<Rule> initial, List<Rule> rules, String action) {
        List<Rule> acc = new ArrayList<>(initial);
        for (Rule rule : rules) {
            if (!matchesAction(rule, action)) continue;
            if (isUniversalPattern(rule.resource())) {
                acc.clear();
                continue;
            }
            acc.add(rule);
        }
        return acc;
    }

    /**
     * Live non-universal rules matching {@code action} that have not been superseded by a later universal rule. Used to
     * preserve scoped {@code ask}/{@code deny} constraints without resurrecting overridden rules.
     */
    public static List<Rule> scopedRules(Value policy, String action) {
        return switch (policy) {
            case Value.Rules rules -> liveScoped(List.of(), rules.rules(), action);
            case Value.Override override -> liveScoped(scopedRules(override.base(), action), override.next(), action);
            case Value.Fallback fallback -> {
                List<Rule> base = scopedRules(fallback.base(), action);
                if (!reachableEffects(fallback.base(), action).contains("ask")) yield base;
                yield concat(scopedRules(fallback.secondary(), action), base);
            }
        };
    }

    @SafeVarargs
    private static List<Rule> flatten(List<Rule>... lists) {
        List<Rule> out = new ArrayList<>();
        for (List<Rule> list : lists) out.addAll(list);
        return out;
    }

    private static List<Rule> concat(List<Rule> first, List<Rule> second) {
        List<Rule> out = new ArrayList<>(first);
        out.addAll(second);
        return out;
    }
}
