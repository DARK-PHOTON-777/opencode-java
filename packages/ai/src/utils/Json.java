package opencode.ai.utils;

import effect4j.Schema;

public final class Json {
    private Json() {}

    public static final Schema<Object> Json = Schema.fromJsonString(Schema.unknown());

    /** Decode a JSON string to its value (throws SchemaError). */
    public static Object decodeJson(Object input) {
        return Schema.decodeUnknownSync(Json, input);
    }

    /** Encode a value to a JSON string (throws SchemaError). */
    public static Object encodeJson(Object value) {
        return Schema.encodeSync(Json, value);
    }
}
