package opencode.core.codemode;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Upstream namespace {@code CodeModeCatalog}. Upstream value/type pairs with one name ({@code Listing},
 * {@code NamespaceSummary}, {@code Summary}) are a record (type) plus a {@code <Name>Schema} constant (value).
 */
public final class Catalog {
    private Catalog() {}

    /** A tool or a namespace of them. */
    public sealed interface Entry permits Tool, Namespace {}

    /** type "tool". signature: read only when the tool can still fit in the remaining inline budget or is looked up. */
    public record Tool(String name, String description, String signature, boolean pinned) implements Entry {
        public Tool(String name, String description, String signature) {
            this(name, description, signature, false);
        }
    }

    /** type "namespace"; description is null when absent. */
    public record Namespace(String name, String description, List<Entry> tools) implements Entry {}

    public record Inventory(List<Entry> tools) {}

    public static final Schema<Rec> ListingSchema = Schema.struct("path", Schema.string(), "line", Schema.string());

    public record Listing(String path, String line) implements Schema.Codec {}

    public static final Schema<Rec> NamespaceSummarySchema = Schema.struct(
            "name", Schema.string(),
            "description", Schema.optionalKey(Schema.string()),
            // Every tool's path, so an update can tell a new tool from one that was not shown.
            "tools", Schema.array(Schema.string()),
            "entries", Schema.array(ListingSchema));

    /** description is null when absent. */
    public record NamespaceSummary(String name, String description, List<String> tools, List<Listing> entries)
            implements Schema.Codec {}

    public static final Schema<Rec> SummarySchema =
            Schema.struct("total", Schema.number(), "namespaces", Schema.array(NamespaceSummarySchema));

    public record Summary(int total, List<NamespaceSummary> namespaces) implements Schema.Codec {}

    /** budget is null when absent. */
    public record Options(Integer budget) {
        public static final Options NONE = new Options(null);
    }

    private static final int DESCRIPTION_LIMIT = 2_000;
    private static final int CHARACTERS_PER_TOKEN = 4;
    // Unpinned tools are found with `search` unless a caller passes a budget for inline listings.
    private static final int INLINE_BUDGET = 0;

    private static int compareText(String left, String right) {
        return left.compareTo(right);
    }

    private record Flat(String path, Tool tool) {}

    private record Flattened(List<Flat> tools, Map<String, Namespace> namespaces) {}

    private static final class State {
        String name;
        String description;
        List<String> tools;
        List<Flat> selectionOrder;
        List<Listing> selectedListings;
        int selectionIndex = 0;
    }

    public static Summary summarize(Inventory inventory) {
        return summarize(inventory, Options.NONE);
    }

    // Keep every namespace visible, then select full listings one per namespace per round, in path order, skipping
    // candidates that exceed the remaining inline budget until the budget is exhausted or no candidates remain.
    public static Summary summarize(Inventory inventory, Options options) {
        int budget = options.budget() != null ? options.budget() : INLINE_BUDGET;
        Flattened flattened = flatten(inventory.tools(), List.of());
        Map<String, List<Flat>> groups = new LinkedHashMap<>();
        for (Flat f : flattened.tools()) {
            int dot = f.path().indexOf('.');
            String key = dot < 0 ? f.path() : f.path().substring(0, dot);
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(f);
        }
        List<String> names = new ArrayList<>(groups.keySet());
        names.sort(Catalog::compareText);
        List<State> namespaces = new ArrayList<>();
        for (String name : names) {
            List<Flat> sorted = new ArrayList<>(groups.get(name));
            sorted.sort(Comparator.comparing(Flat::path, Catalog::compareText));
            Namespace ns = flattened.namespaces().get(name);
            State s = new State();
            s.name = name;
            s.description = ns == null ? null : ns.description();
            s.tools = sorted.stream().map(Flat::path).toList();
            s.selectionOrder = sorted.stream().filter(e -> !e.tool().pinned()).toList();
            s.selectedListings = new ArrayList<>(
                    sorted.stream().filter(e -> e.tool().pinned()).map(Catalog::listing).toList());
            namespaces.add(s);
        }

        Set<State> active = new LinkedHashSet<>(namespaces);
        // TODO (upstream): Bound namespace discovery once large namespace inventories can no longer stay inline.
        int remaining = budget;
        for (State n : namespaces) remaining -= cost(namespaceLine(n.name, n.description, n.tools, null));
        for (State n : namespaces) for (Listing l : n.selectedListings) remaining -= cost(l.line());
        while (remaining > 0 && !active.isEmpty()) {
            for (State namespace : new ArrayList<>(active)) {
                if (remaining <= 0) break;
                if (namespace.selectionIndex >= namespace.selectionOrder.size()) {
                    active.remove(namespace);
                    continue;
                }
                Flat entry = namespace.selectionOrder.get(namespace.selectionIndex);
                namespace.selectionIndex += 1;
                if (namespace.selectionIndex == namespace.selectionOrder.size()) active.remove(namespace);
                String suffix = unpinnedSuffix(entry.tool().description());
                if (cost("  - " + suffix) > remaining) continue;
                Listing candidate = new Listing(entry.path(), "  - " + entry.tool().signature() + suffix);
                int candidateCost = cost(candidate.line());
                if (candidateCost > remaining) continue;
                namespace.selectedListings.add(candidate);
                remaining -= candidateCost;
            }
        }

        List<NamespaceSummary> out = new ArrayList<>();
        for (State n : namespaces) out.add(new NamespaceSummary(n.name, n.description, n.tools, n.selectedListings));
        return new Summary(flattened.tools().size(), out);
    }

    /** Looks up any tool's listing as the catalog would show it (null when unknown). */
    public static Function<String, Listing> lookup(Inventory inventory) {
        Map<String, Flat> tools = new LinkedHashMap<>();
        for (Flat f : flatten(inventory.tools(), List.of()).tools()) tools.put(f.path(), f);
        return path -> {
            Flat entry = tools.get(path);
            return entry == null ? null : listing(entry);
        };
    }

    private static Listing listing(Flat entry) {
        if (entry.tool().pinned()) {
            String[] parts = entry.tool().description().strip().split("\n", -1);
            String first = parts.length > 0 ? parts[0] : "";
            String suffix = first.isEmpty() ? "" : " // " + first.stripTrailing();
            List<String> lines = new ArrayList<>();
            lines.add("  - " + entry.tool().signature() + suffix);
            for (int i = 1; i < parts.length; i++) lines.add(("    // " + parts[i]).stripTrailing());
            return new Listing(entry.path(), String.join("\n", lines));
        }
        return new Listing(entry.path(), "  - " + entry.tool().signature() + unpinnedSuffix(entry.tool().description()));
    }

    private static String unpinnedSuffix(String description) {
        int nl = description.indexOf('\n');
        String firstLine = (nl < 0 ? description : description.substring(0, nl)).strip();
        String text = firstLine.length() > DESCRIPTION_LIMIT
                ? firstLine.substring(0, DESCRIPTION_LIMIT - 3) + "..."
                : firstLine;
        return text.isEmpty() ? "" : " // " + text;
    }

    private static Flattened flatten(List<Entry> entries, List<String> path) {
        List<Flat> tools = new ArrayList<>();
        Map<String, Namespace> namespaces = new LinkedHashMap<>();
        for (Entry entry : entries) {
            if (entry instanceof Tool t) {
                List<String> p = new ArrayList<>(path);
                p.add(t.name());
                tools.add(new Flat(String.join(".", p), t));
                continue;
            }
            Namespace ns = (Namespace) entry;
            List<String> next = new ArrayList<>(path);
            next.add(ns.name());
            namespaces.put(String.join(".", next), ns);
            Flattened nested = flatten(ns.tools(), next);
            tools.addAll(nested.tools());
            namespaces.putAll(nested.namespaces());
        }
        return new Flattened(tools, namespaces);
    }

    public static String namespaceLine(NamespaceSummary namespace) {
        return namespaceLine(namespace.name(), namespace.description(), namespace.tools(), namespace.entries());
    }

    /** entries may be null (none shown); description may be null. */
    public static String namespaceLine(String name, String description, List<String> tools, List<Listing> entries) {
        int shown = entries == null ? 0 : entries.size();
        String count = tools.size() == 1 ? "1 tool" : tools.size() + " tools";
        String label = shown == tools.size() ? count : shown == 0 ? count + ", none shown" : count + ", " + shown + " shown";
        return "- " + name + " (" + label + ")" + (description == null ? "" : " // " + description);
    }

    public static int cost(String text) {
        return (int) Math.round((double) text.length() / CHARACTERS_PER_TOKEN);
    }
}
