package opencode.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Upstream {@code cost.ts}: the USD a call cost by models.dev v2 pricing.
 *
 * <p>{@code Cost}, {@code CostWhen}, {@code CostFactor}, {@code ModalityCost} (schema/options) and {@code Usage}
 * (schema/events) are plain JSON objects in the TS source; they are kept as {@link JsonNode} so the rule merge and
 * matching keep the upstream semantics field for field. A fact whose value is {@code null} is undefined.
 */
public final class Cost {
    private Cost() {}

    /**
     * Facts a request ran with, by models.dev condition key (upstream {@code Facts}): a {@code Map<String, Object>} whose
     * values are String, Number or Boolean. A rule naming a key with no fact (a missing or null entry) is skipped.
     */

    /** A price line: the side, its unit, the quantity priced and the USD it cost. */
    public record Item(String side, String unit, double quantity, double usd) {}

    private static final JsonNodeFactory F = JsonNodeFactory.instance;

    /**
     * The USD a call cost: matching overrides merge over each side's prices in order, then every matching multiplier
     * scales them. Prices are per million tokens or characters, and per unit otherwise.
     */
    public static double estimateCost(JsonNode cost, JsonNode usage, Map<String, Object> facts) {
        List<JsonNode> multipliers = new ArrayList<>();
        for (JsonNode rule : array(cost, "multipliers")) {
            if (Boolean.TRUE.equals(matches(rule.get("when"), facts))) multipliers.add(rule);
        }
        Factor factor = path -> {
            double product = 1;
            for (JsonNode rule : multipliers) product *= factorAt(rule.get("factor"), path);
            return product;
        };
        List<Item> media = new ArrayList<>();
        for (String modality : List.of("image", "audio", "video")) {
            for (String side : List.of("input", "output")) {
                media.add(price(cost, usage, facts, factor, modality, side, 0));
            }
        }
        List<Item> text = new ArrayList<>();
        for (String side : List.of("input", "output")) {
            text.add(price(cost, usage, facts, factor, "text", side, tokens(media, side)));
        }
        JsonNode search = cost.has("webSearch") ? override(cost.get("webSearch"), facts) : null;
        double total = 0;
        for (Item item : text) total += item.usd();
        for (Item item : media) total += item.usd();
        double searches = num(usage, "webSearches", 0);
        double searchPrice = search == null ? 0 : num(search, "price", 0);
        return total + (searches * searchPrice * factor.of(List.of("webSearch", "price"))) / 1000;
    }

    /** Sums the token quantities of media items on one side that a modality prices on its own. */
    private static double tokens(List<Item> media, String side) {
        double sum = 0;
        for (Item item : media) {
            if (item.side().equals(side) && "token".equals(item.unit())) sum += item.quantity();
        }
        return sum;
    }

    private interface Factor {
        double of(List<String> path);
    }

    private static Item price(JsonNode cost, JsonNode usage, Map<String, Object> facts, Factor factor, String modality,
                              String side, double pricedElsewhere) {
        JsonNode source = cost.path(modality).path(side);
        boolean missing = source.isMissingNode() || source.isNull();
        String unit = missing ? "token" : text(source, "unit", "token");
        if (missing) return new Item(side, unit, 0, 0);
        JsonNode prices = override(source, facts);
        double perUnit = "token".equals(unit) || "character".equals(unit) ? 1_000_000 : 1;
        Amount at = (amount, value, path) -> (amount * valueOr(value, 0) * factor.of(prefixed(modality, side, path)))
                / perUnit;
        if (!"text".equals(modality) || !"token".equals(unit)) {
            double quantity = quantityOf(usage, modality, side, unit);
            return new Item(side, unit, quantity, at.of(quantity, num(prices, "price"), List.of("price")));
        }
        if ("output".equals(side)) {
            double reasoning = num(usage, "reasoningTokens", 0);
            double visible = num(usage, "outputTokens", 0) - reasoning - pricedElsewhere;
            JsonNode reasoningNode = prices.get("reasoning");
            Double reasoningPrice = reasoningNode == null ? null : numberOrNull(reasoningNode);
            double usd = at.of(visible, num(prices, "price"), List.of("price"))
                    + at.of(reasoning, reasoningPrice != null ? reasoningPrice : num(prices, "price"),
                    reasoningPrice == null ? List.of("price") : List.of("reasoning"));
            return new Item(side, unit, visible + reasoning, usd);
        }
        JsonNode cache = prices.get("cache");
        double read = num(usage, "cacheReadInputTokens", 0);
        double write = num(usage, "cacheWriteInputTokens", 0);
        double fresh = (usage.has("nonCachedInputTokens") && !usage.get("nonCachedInputTokens").isNull()
                ? num(usage, "nonCachedInputTokens", 0)
                : num(usage, "inputTokens", 0) - read - write) - pricedElsewhere;
        Double cacheRead = cache == null ? null : numberOrNull(cache.get("read"));
        if (cacheRead == null && cache != null && cache.has("explicit")) cacheRead = numberOrNull(cache.get("explicit").get("read"));
        JsonNode writeNode = cache == null ? null : cache.get("write");
        if (writeNode == null && cache != null && cache.has("explicit")) writeNode = cache.get("explicit").get("write");
        double writePrice;
        if (writeNode != null && writeNode.isObject()) {
            Iterator<JsonNode> values = writeNode.elements();
            writePrice = values.hasNext() ? valueOr(numberOrNull(values.next()), 0) : 0;
        } else {
            writePrice = valueOr(numberOrNull(writeNode), num(prices, "price"));
        }
        double usd = at.of(fresh, num(prices, "price"), List.of("price"))
                + at.of(read, valueOr(cacheRead, num(prices, "price")), List.of("cache", "read"))
                // One cache write price: the first lifetime listed.
                + at.of(write, writePrice, List.of("cache", "write"));
        return new Item(side, unit, fresh + read + write, usd);
    }

    private interface Amount {
        double of(double amount, Double value, List<String> path);
    }

    private static List<String> prefixed(String modality, String side, List<String> path) {
        List<String> out = new ArrayList<>(List.of(modality, side));
        out.addAll(path);
        return out;
    }

    private static double quantityOf(JsonNode usage, String modality, String side, String unit) {
        if ("text".equals(modality)) {
            return "character".equals(unit) && "input".equals(side)
                    ? num(usage.path("experimental"), "inputCharacters", 0) : 0;
        }
        JsonNode meter = usage.path(modality).path(side);
        if ("token".equals(unit)) return num(meter, "tokens", 0);
        if ("image".equals(unit)) return num(meter, "images", 0);
        if ("megapixel".equals(unit)) return num(meter, "megapixels", 0);
        double seconds = num(meter, "seconds", 0);
        if ("second".equals(unit)) return seconds;
        if ("minute".equals(unit)) return seconds / 60;
        return 0;
    }

    /** Matching overrides merge field by field, nested objects included, in order (upstream {@code override}). */
    private static JsonNode override(JsonNode prices, Map<String, Object> facts) {
        JsonNode merged = prices;
        for (JsonNode item : array(prices, "overrides")) {
            if (Boolean.TRUE.equals(matches(item.get("when"), facts))) merged = merge(merged, item);
        }
        return merged;
    }

    /** Field-by-field merge: a patch field that is set wins; nested objects merge; {@code when} keeps the base. */
    private static JsonNode merge(JsonNode base, JsonNode patch) {
        ObjectNode out = F.objectNode();
        Iterator<Map.Entry<String, JsonNode>> baseFields = base.fields();
        while (baseFields.hasNext()) {
            Map.Entry<String, JsonNode> entry = baseFields.next();
            out.set(entry.getKey(), entry.getValue());
        }
        Iterator<Map.Entry<String, JsonNode>> patchFields = patch.fields();
        while (patchFields.hasNext()) {
            Map.Entry<String, JsonNode> entry = patchFields.next();
            String key = entry.getKey();
            JsonNode right = entry.getValue();
            JsonNode left = base.get(key);
            if ("when".equals(key)) {
                if (left != null) out.set(key, left);
                continue;
            }
            if (right == null) {
                if (left != null) out.set(key, left);
                continue;
            }
            if (left != null && left.isObject() && right.isObject()) out.set(key, merge(left, right));
            else out.set(key, right);
        }
        return out;
    }

    /**
     * True or false when every key it names has a fact; null (undefined) otherwise, which skips the rule. A missing
     * {@code when} matches (upstream {@code matches} over an empty object).
     */
    static Boolean matches(JsonNode when, Map<String, Object> facts) {
        if (when == null || !when.isObject()) return true;
        List<Boolean> results = new ArrayList<>();
        Iterator<Map.Entry<String, JsonNode>> fields = when.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            String key = entry.getKey();
            JsonNode value = entry.getValue();
            if ("all".equals(key)) {
                List<Boolean> each = new ArrayList<>();
                for (JsonNode item : value) each.add(matches(item, facts));
                results.add(every(each));
            } else if ("any".equals(key)) {
                List<Boolean> each = new ArrayList<>();
                for (JsonNode item : value) each.add(matches(item, facts));
                results.add(each.contains(null) ? null : each.contains(true));
            } else if ("not".equals(key)) {
                Boolean inner = matches(value, facts);
                results.add(inner == null ? null : !inner);
            } else {
                Object fact = facts.get(key);
                results.add(fact == null ? null : holds(value, fact));
            }
        }
        return every(results);
    }

    /** Null when any result is undefined; otherwise whether all are true. */
    private static Boolean every(List<Boolean> results) {
        if (results.contains(null)) return null;
        for (Boolean result : results) {
            if (!result) return false;
        }
        return true;
    }

    private static boolean holds(JsonNode condition, Object fact) {
        if (condition.has("equals")) return sameValue(fact, condition.get("equals"));
        if (condition.has("in")) {
            for (JsonNode item : condition.get("in")) {
                if (sameValue(fact, item)) return true;
            }
            return false;
        }
        if (condition.has("gt")) return order(fact, condition.get("gt")) > 0;
        if (condition.has("gte")) return order(fact, condition.get("gte")) >= 0;
        if (condition.has("lt")) return order(fact, condition.get("lt")) < 0;
        if (condition.has("lte")) return order(fact, condition.get("lte")) <= 0;
        return false;
    }

    private static boolean sameValue(Object fact, JsonNode node) {
        if (fact instanceof Number n && node.isNumber()) return n.doubleValue() == node.asDouble();
        if (fact instanceof String s && node.isTextual()) return s.equals(node.asText());
        if (fact instanceof Boolean b && node.isBoolean()) return b == node.asBoolean();
        return false;
    }

    /** Strings compare lexicographically, so ISO dates and "HH:MM" times work. Mixed types never match (NaN). */
    private static double order(Object fact, JsonNode value) {
        if (fact instanceof Number n && value.isNumber()) return n.doubleValue() - value.asDouble();
        if (fact instanceof String s && value.isTextual()) {
            int c = s.compareTo(value.asText());
            return c < 0 ? -1 : c > 0 ? 1 : 0;
        }
        return Double.NaN;
    }

    /** A number scales every price; an object scales the ones its path names, a cache write by its first lifetime. */
    private static double factorAt(JsonNode factor, List<String> path) {
        JsonNode node = factor;
        for (String key : path) {
            if (node == null || node.isNumber()) continue;
            node = node.isObject() ? node.get(key) : null;
        }
        if (node == null) return 1;
        if (node.isNumber()) return node.asDouble();
        Iterator<JsonNode> values = node.elements();
        if (values.hasNext()) {
            JsonNode first = values.next();
            if (first.isNumber()) return first.asDouble();
        }
        return 1;
    }

    /** The facts a finished call ran with: its context size and date, and the service tier its body asked for. */
    public static Map<String, Object> costFacts(JsonNode usage, JsonNode body, Instant now) {
        String tier = null;
        if (body != null && body.path("service_tier").isTextual()) tier = body.get("service_tier").asText();
        else if (body != null && "fast".equals(body.path("speed").asText(null))) tier = "fast";
        Map<String, Object> facts = new HashMap<>();
        Double context = usage.hasNonNull("contextTokens") ? usage.get("contextTokens").asDouble()
                : usage.hasNonNull("inputTokens") ? usage.get("inputTokens").asDouble() : null;
        facts.put("context", context);
        facts.put("serviceTier", tier);
        facts.put("batch", false);
        facts.put("date", DateTimeFormatter.ISO_LOCAL_DATE.format(now.atOffset(ZoneOffset.UTC)));
        facts.put("utcDays", List.of("sun", "mon", "tue", "wed", "thu", "fri", "sat")
                .get(now.atOffset(ZoneOffset.UTC).getDayOfWeek().getValue() % 7));
        String iso = now.toString();
        facts.put("utcHours", iso.substring(11, 16));
        return facts;
    }

    private static List<JsonNode> array(JsonNode node, String key) {
        List<JsonNode> out = new ArrayList<>();
        JsonNode list = node.get(key);
        if (list != null && list.isArray()) list.forEach(out::add);
        return out;
    }

    private static double num(JsonNode node, String key, double fallback) {
        JsonNode value = node == null ? null : node.get(key);
        return value != null && value.isNumber() ? value.asDouble() : fallback;
    }

    private static double num(JsonNode node, String key) {
        return num(node, key, 0);
    }

    private static Double numberOrNull(JsonNode node) {
        return node != null && node.isNumber() ? node.asDouble() : null;
    }

    private static double valueOr(Double value, double fallback) {
        return value != null ? value : fallback;
    }

    private static String text(JsonNode node, String key, String fallback) {
        JsonNode value = node.get(key);
        return value != null && value.isTextual() ? value.asText() : fallback;
    }
}
