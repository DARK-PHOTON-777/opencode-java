package opencode.schema;

import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Upstream {@code export * as Event from "./event.js"}.
 * Statics: {@code ID.create()} -> {@link #ID_create()}. A definition is a schema with statics, modelled by
 * {@link Definition} (its {@link Definition#schema()} is the envelope struct).
 */
public final class Event {
    private Event() {}

    public static final Schema<String> ID = Schema.string()
        .check(Schema.isStartingWith("evt_"))
        .branded("Event.ID")
        .annotate("identifier", "Event.ID");

    public static String ID_create() {
        return Schema.decodeUnknownSync(ID, "evt_" + Identifier.ascending());
    }

    /**
     * Position in one aggregate's durable log. Values originate from the durable
     * event envelope and synced markers;
     * {@code after} cursors accept only values that came from those sources.
     */
    public static final Schema<Number> Seq = Schema.integer()
        .check(Schema.isGreaterThanOrEqualTo(0))
        .branded("Event.Seq")
        .annotate("identifier", "Event.Seq");

    /** Durable schema version of one event type, from the event definition that committed it. */
    public static final Schema<Number> Version = Schema.integer()
        .check(Schema.isGreaterThanOrEqualTo(1))
        .branded("Event.Version")
        .annotate("identifier", "Event.Version");

    private static final Schema<Rec> DurableEnvelopeSchema = Schema.struct(
        "aggregateID", Schema.string(),
        "seq", Seq,
        "version", Version);

    public record DurableEnvelope(String aggregateID, Number seq, Number version) implements Schema.Codec {}

    /** {@code { version, aggregate }} of a durable definition. */
    public record Durable(int version, String aggregate) {}

    /**
     * {@code DurableDefinition | EphemeralDefinition}. {@code durability} is "durable" or "ephemeral";
     * {@code durable} is null for ephemeral definitions.
     */
    public record Definition(Schema<Rec> schema, String type, String durability, Durable durable, Schema<Rec> data) {}

    /** {@code Payload<D>}: durable is null for ephemeral payloads; location/metadata may be null. */
    public record Payload(
        String id, String type, Number created, Object data, Rec location, Map<String, Object> metadata,
        DurableEnvelope durable) implements Schema.Codec {}

    /** {@code Input<Type, Fields>}; identifier and durable may be null. */
    public record Input(String type, String identifier, Durable durable, Map<String, Schema<?>> schema) {}

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static Definition durable(Input input) {
        if (input.durable() == null) throw new IllegalArgumentException("durable() requires input.durable");
        Schema<Rec> data = Schema.struct(input.schema());
        int version = input.durable().version();
        Schema<Object> versionSchema = (Schema<Object>) (Schema) Schema.<Object>literal(version).transform(
            (Schema) Schema.toType(Version),
            (java.util.function.Function) (Object ignored) -> Long.valueOf(version),
            (java.util.function.Function) (Object ignored) -> Long.valueOf(version));
        Schema<Rec> durable = Schema.struct(
            "aggregateID", DurableEnvelopeSchema.fields().get("aggregateID"),
            "seq", DurableEnvelopeSchema.fields().get("seq"),
            "version", versionSchema);
        Schema<Rec> schema = Schema.struct(
                "id", ID,
                "created", Schema.finite(),
                "metadata", optional(Schema.record(Schema.string(), Schema.unknown())),
                "type", Schema.literal(input.type()),
                "durable", durable,
                "location", optional(Location.Ref),
                "data", data)
            .annotate("identifier", input.identifier() != null ? input.identifier() : input.type());
        return new Definition(schema, input.type(), "durable", input.durable(), data);
    }

    public static Definition ephemeral(Input input) {
        Schema<Rec> data = Schema.struct(input.schema());
        Schema<Rec> schema = Schema.struct(
                "id", ID,
                "created", Schema.finite(),
                "metadata", optional(Schema.record(Schema.string(), Schema.unknown())),
                "type", Schema.literal(input.type()),
                "location", optional(Location.Ref),
                "data", data)
            .annotate("identifier", input.identifier() != null ? input.identifier() : input.type());
        return new Definition(schema, input.type(), "ephemeral", null, data);
    }

    /** Convenience: {@code ephemeral({ type, schema })}. */
    public static Definition ephemeral(String type, Map<String, Schema<?>> schema) {
        return ephemeral(new Input(type, null, null, schema));
    }

    /** Convenience: {@code durable({ type, durable, schema })}. */
    public static Definition durable(String type, Durable durable, Map<String, Schema<?>> schema) {
        return durable(new Input(type, null, durable, schema));
    }

    /** {@code Object.freeze(definitions)}. */
    public static List<Definition> inventory(Definition... definitions) {
        return Collections.unmodifiableList(new ArrayList<>(List.of(definitions)));
    }

    public static Map<String, Definition> latest(List<Definition> definitions) {
        Map<String, Definition> result = new LinkedHashMap<>();
        for (Definition definition : definitions) {
            Definition existing = result.get(definition.type());
            if (existing == null) {
                result.put(definition.type(), definition);
                continue;
            }
            if (definition.durable() != null && existing.durable() != null
                && definition.durable().version() != existing.durable().version()) {
                if (definition.durable().version() > existing.durable().version()) {
                    result.put(definition.type(), definition);
                }
                continue;
            }
            if (definition != existing) {
                throw new RuntimeException("Duplicate latest event definition for " + definition.type());
            }
        }
        return Collections.unmodifiableMap(result);
    }

    public static String versionedType(String type, int version) {
        return type + "." + version;
    }

    public static Map<String, Definition> durableMap(List<Definition> definitions) {
        Map<String, Definition> result = new LinkedHashMap<>();
        for (Definition definition : definitions) {
            if (!Objects.equals(definition.durability(), "durable")) continue;
            String key = versionedType(definition.type(), definition.durable().version());
            if (result.containsKey(key)) {
                throw new RuntimeException("Duplicate durable event definition for " + key);
            }
            result.put(key, definition);
        }
        return Collections.unmodifiableMap(result);
    }
}
