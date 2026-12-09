package opencode.core.v1.config;

import com.fasterxml.jackson.databind.JsonNode;
import effect4j.Schema;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Port of v1/config/permission.ts (namespace {@code ConfigPermissionV1}).
 *
 * <p>Permission rules are last-match-wins, so author key order is policy: object inputs decode to an ordered list of
 * {@code [key, value]} tuples read directly from the input.
 */
public final class Permission {
    private Permission() {}

    private static final Schema<java.lang.Object> OBJECT_KEYWORD = Schema.declare(
            o -> o instanceof Map<?, ?> || o instanceof List<?> || (o instanceof JsonNode n && n.isContainerNode()),
            "object");

    private static boolean isArray(java.lang.Object input) {
        return input instanceof List<?> || (input instanceof JsonNode n && n.isArray());
    }

    /** Upstream {@code Action}. */
    public static final Schema<java.lang.Object> Action =
            Schema.literals("ask", "allow", "deny").annotate("identifier", "PermissionActionConfig");

    /** Upstream {@code Entries}. */
    public static Schema<List<List<java.lang.Object>>> Entries(Schema<?> value) {
        return OBJECT_KEYWORD
                .check(Schema.makeFilter(input -> isArray(input) ? "Expected an object" : null, Map.of("expected", "an object")))
                .pipe(Schema.<java.lang.Object, List<List<java.lang.Object>>, java.lang.Object>decodeTo(
                        Schema.array(Schema.tuple(Schema.string(), value)),
                        Permission::entriesOf,
                        Permission::objectFromEntries));
    }

    private static java.lang.Object entriesOf(java.lang.Object input) {
        List<List<java.lang.Object>> out = new ArrayList<>();
        if (input instanceof JsonNode node) {
            node.fields().forEachRemaining(e -> out.add(java.util.Arrays.asList(e.getKey(), e.getValue())));
        } else if (input instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) out.add(java.util.Arrays.asList(e.getKey(), e.getValue()));
        }
        return out;
    }

    private static java.lang.Object objectFromEntries(java.lang.Object entries) {
        Map<String, java.lang.Object> out = new LinkedHashMap<>();
        for (java.lang.Object e : (List<?>) entries) {
            List<?> pair = (List<?>) e;
            out.put((String) pair.get(0), pair.get(1));
        }
        return out;
    }

    /** Upstream {@code Object}. */
    public static final Schema<List<List<java.lang.Object>>> Object_ =
            Entries(Action).annotate("identifier", "PermissionObjectConfig");

    /** Upstream {@code Rule}. */
    public static final Schema<java.lang.Object> Rule =
            Schema.<java.lang.Object>union(Action, Object_).annotate("identifier", "PermissionRuleConfig");

    private static final Set<String> ACTION_ONLY = Set.of("question", "websearch", "doom_loop");

    /** Upstream {@code Info}. */
    public static final Schema<List<List<java.lang.Object>>> Info = Schema.<java.lang.Object>union(Action, OBJECT_KEYWORD)
            .pipe(Schema.<java.lang.Object, List<List<java.lang.Object>>, java.lang.Object>decodeTo(
                    Entries(Rule),
                    input -> {
                        if (input instanceof String s) {
                            Map<String, java.lang.Object> m = new LinkedHashMap<>();
                            m.put("*", s);
                            return m;
                        }
                        return input;
                    },
                    java.util.function.Function.identity()))
            .check(Schema.makeFilter(
                    rules -> ((List<?>) rules).stream().allMatch(r -> {
                        List<?> pair = (List<?>) r;
                        return !ACTION_ONLY.contains(pair.get(0)) || pair.get(1) instanceof String;
                    }),
                    Map.of("expected", "question, websearch, and doom_loop to be ask, allow, or deny")))
            .annotate("identifier", "PermissionConfig");
}
