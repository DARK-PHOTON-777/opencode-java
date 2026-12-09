package opencode.schema;

import static opencode.schema.Event.ephemeral;
import static opencode.schema.Event.inventory;
import static opencode.schema.Schema.NonNegativeInt;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;
import java.util.Map;

/** Upstream {@code export * as Form from "./form.js"}. Statics: {@code ID.create(id?)} -> {@link #ID_create(String)}. */
public final class Form {
    private Form() {}

    private static final Schema<String> IDSchema = Schema.string()
        .check(Schema.isStartingWith("frm_"))
        .branded("Form.ID")
        .annotate("identifier", "Form.ID");

    public static final Schema<String> ID = IDSchema;

    public static String ID_create() {
        return ID_create(null);
    }

    public static String ID_create(String id) {
        return Schema.decodeUnknownSync(IDSchema, id != null ? id : "frm_" + Identifier.ascending());
    }

    public static final Schema<Rec> Metadata = Schema.record(Schema.string(), Schema.unknown())
        .annotate("identifier", "Form.Metadata");

    /** {@code Option}: description may be null. */
    public record Option(String value, String label, String description) implements Schema.Codec {}

    public static final Schema<Rec> Option = Schema.struct(
            "value", Schema.string(),
            "label", Schema.string(),
            "description", optional(Schema.string()))
        .annotate("identifier", "Form.Option");

    // One visibility condition on a field. A field's `when` is a list of conditions that must all
    // hold (AND) against the current answers for the field to be active. Semantics:
    // - `value` must match the referenced field's type; against a multiselect answer, `eq` means
    //   "selection includes value" and `neq` means "selection does not include value".
    // - An unanswered referenced field makes the condition false for both ops.
    // - `key` must reference a field defined earlier in the form's field list.
    // Inactive fields are neither required nor answerable.
    /** {@code When}: value is String | Number | Boolean. */
    public record When(String key, String op, Object value) implements Schema.Codec {}

    public static final Schema<Rec> When = Schema.struct(
            "key", Schema.string(),
            "op", Schema.literals("eq", "neq"),
            "value", Schema.<Object>union(Schema.string(), Schema.number(), Schema.bool()))
        .annotate("identifier", "Form.When");

    /** {@code FieldBase} spread: key, title, description, required, hidden, when. */
    private static Map<String, Schema<?>> fieldBase() {
        return Schema.fields(
            "key", Schema.string(),
            "title", optional(Schema.string()),
            "description", optional(Schema.string()),
            "required", optional(Schema.bool()),
            "hidden", optional(Schema.bool()).annotate("description",
                "Skip the interactive authentication prompt and use the default unless an answer is supplied"),
            "when", optional(Schema.array(When)));
    }

    /** Common optional members of every field record are null when absent. */
    public record StringField(String key, String title, String description, Boolean required, Boolean hidden,
        List<When> when, String type, String format, Number minLength, Number maxLength, String pattern,
        String placeholder, String default_, List<Option> options, Boolean custom) implements Schema.Codec {}

    public static final Schema<Rec> StringField = Schema.struct(Schema.fieldsOf(fieldBase(),
            "type", Schema.literal("string"),
            "format", optional(Schema.literals("email", "uri", "date", "date-time")),
            "minLength", optional(NonNegativeInt),
            "maxLength", optional(NonNegativeInt),
            "pattern", optional(Schema.string()),
            "placeholder", optional(Schema.string()),
            "default", optional(Schema.string()),
            "options", optional(Schema.array(Option)),
            "custom", optional(Schema.bool())))
        .annotate("identifier", "Form.StringField");

    public record NumberField(String key, String title, String description, Boolean required, Boolean hidden,
        List<When> when, String type, Number minimum, Number maximum, Number default_) implements Schema.Codec {}

    public static final Schema<Rec> NumberField = Schema.struct(Schema.fieldsOf(fieldBase(),
            "type", Schema.literal("number"),
            "minimum", optional(Schema.number()),
            "maximum", optional(Schema.number()),
            "default", optional(Schema.number())))
        .annotate("identifier", "Form.NumberField");

    public record IntegerField(String key, String title, String description, Boolean required, Boolean hidden,
        List<When> when, String type, Number minimum, Number maximum, Number default_) implements Schema.Codec {}

    public static final Schema<Rec> IntegerField = Schema.struct(Schema.fieldsOf(fieldBase(),
            "type", Schema.literal("integer"),
            "minimum", optional(Schema.number()),
            "maximum", optional(Schema.number()),
            "default", optional(Schema.number())))
        .annotate("identifier", "Form.IntegerField");

    public record BooleanField(String key, String title, String description, Boolean required, Boolean hidden,
        List<When> when, String type, Boolean default_) implements Schema.Codec {}

    public static final Schema<Rec> BooleanField = Schema.struct(Schema.fieldsOf(fieldBase(),
            "type", Schema.literal("boolean"),
            "default", optional(Schema.bool())))
        .annotate("identifier", "Form.BooleanField");

    public record MultiselectField(String key, String title, String description, Boolean required, Boolean hidden,
        List<When> when, String type, List<Option> options, Number minItems, Number maxItems, Boolean custom,
        List<String> default_) implements Schema.Codec {}

    public static final Schema<Rec> MultiselectField = Schema.struct(Schema.fieldsOf(fieldBase(),
            "type", Schema.literal("multiselect"),
            "options", Schema.array(Option),
            "minItems", optional(NonNegativeInt),
            "maxItems", optional(NonNegativeInt),
            "custom", optional(Schema.bool()),
            "default", optional(Schema.array(Schema.string()))))
        .annotate("identifier", "Form.MultiselectField");

    public record ExternalField(String key, String type, String url, String title, String description)
        implements Schema.Codec {}

    public static final Schema<Rec> ExternalField = Schema.struct(
            "key", Schema.string(),
            "type", Schema.literal("external"),
            "url", Schema.string(),
            "title", optional(Schema.string()),
            "description", optional(Schema.string()))
        .annotate("identifier", "Form.ExternalField");

    /** Tagged union of the six field structs (decoded Rec with a {@code type} tag). */
    public static final Schema<Object> Field = Schema.<Object>union(
            StringField, NumberField, IntegerField, BooleanField, MultiselectField, ExternalField)
        .pipe(Schema.toTaggedUnion("type"), Schema.annotated(Map.of("identifier", "Form.Field")));

    public static final Schema<List<Object>> Fields = Schema.nonEmptyArray(Field).annotate("identifier", "Form.Fields");

    private static Map<String, Schema<?>> infoBase() {
        return Schema.fields(
            "id", ID,
            // This should be typed as SessionID. It is a plain string only because MCP elicitation
            // temporarily needs the `"global"` sentinel owner, which is not a real session. Once
            // elicitations can be attributed to real sessions, revert this to SessionID. Do not rely
            // on non-session owners anywhere else.
            "sessionID", Schema.string(),
            "title", Schema.string(),
            "metadata", optional(Metadata));
    }

    /** {@code Info}: metadata may be null; fields are decoded field Recs. */
    public record Info(String id, String sessionID, String title, Map<String, Object> metadata, List<Rec> fields)
        implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.struct(Schema.fieldsOf(infoBase(), "fields", Fields))
        .annotate("identifier", "Form.Info");

    /** {@code String | Number | Boolean | Array<String>}. */
    public static final Schema<Object> Value = Schema.<Object>union(
            Schema.string(), Schema.number(), Schema.bool(), Schema.array(Schema.string()))
        .annotate("identifier", "Form.Value");

    public static final Schema<Rec> Answer = Schema.record(Schema.string(), Value).annotate("identifier", "Form.Answer");

    public static final Schema<Object> State = Schema.<Object>union(
            Schema.struct("status", Schema.literal("pending")),
            Schema.struct("status", Schema.literal("answered"), "answer", Answer),
            // A message tells the asker why nobody answered, e.g. a non-interactive client.
            Schema.struct("status", Schema.literal("cancelled"), "message", optional(Schema.string())))
        .pipe(Schema.toTaggedUnion("status"))
        .annotate("identifier", "Form.State");

    /** {@code Detail}: Info fields plus {@code state} (decoded {@link #State} Rec). */
    public record Detail(String id, String sessionID, String title, Map<String, Object> metadata, List<Rec> fields,
        Rec state) implements Schema.Codec {}

    public static final Schema<Rec> Detail = Schema.struct(Schema.fieldsOf(Info.fields(), "state", State))
        .annotate("identifier", "Form.Detail");

    public record Reply(Rec answer) implements Schema.Codec {}

    public static final Schema<Rec> Reply = Schema.struct("answer", Answer).annotate("identifier", "Form.Reply");

    private static final opencode.schema.Event.Definition Created = ephemeral("form.created", Schema.fields("form", Info));
    private static final opencode.schema.Event.Definition Replied = ephemeral("form.replied", Schema.fields(
        "id", ID, "sessionID", Schema.string(), "answer", Answer));
    private static final opencode.schema.Event.Definition Cancelled = ephemeral("form.cancelled", Schema.fields(
        "id", ID, "sessionID", Schema.string()));

    public static final class Event {
        private Event() {}

        public static final opencode.schema.Event.Definition Created = Form.Created;
        public static final opencode.schema.Event.Definition Replied = Form.Replied;
        public static final opencode.schema.Event.Definition Cancelled = Form.Cancelled;
        public static final List<opencode.schema.Event.Definition> Definitions =
            inventory(Form.Created, Form.Replied, Form.Cancelled);
    }
}
