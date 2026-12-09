package opencode.schema;

import java.util.List;
import java.util.Map;

/**
 * Upstream {@code export * as Rpc from "./rpc.js"}.
 *
 * Most of the module is TypeScript type-level machinery ({@code Input}, {@code Output}, {@code HandlerOutput},
 * {@code ErrorName}, {@code HandlerError}, {@code MethodError}, {@code ErrorArguments}, {@code ErrorFactory},
 * {@code EventInput}, {@code EventData}, {@code EventPayload}, ...) that has no JVM runtime representation; those
 * are intentionally erased. The data shapes are records and the one runtime export, {@code define}, is ported.
 * A value schema ({@code Tool.ValueSchema}, {@code PortableValueSchema}, {@code EventValueSchema}) is an
 * {@code Object}: an {@link effect4j.Schema} or a JSON Schema {@code Map}.
 */
public final class Rpc {
    private Rpc() {}

    /**
     * {@code ErrorMap}: error name to value schema; names starting with {@code rpc.} are reserved. A null map means
     * the method has no {@code errors}.
     */
    public record Method(Object input, Object output, Map<String, Object> errors) {}

    /** {@code PortableMethod}: a {@link Method} whose schemas are StandardSchema or JSON Schema (never an Effect codec). */
    public record PortableMethod(Object input, Object output, Map<String, Object> errors) {}

    public record EventDefinition(Object schema) {}

    /** {@code PortableEventDefinition}. */
    public record PortableEventDefinition(Object schema) {}

    public record Definition(String id, Map<String, Method> methods, Map<String, EventDefinition> events) {}

    public record PortableDefinition(
        String id, Map<String, PortableMethod> methods, Map<String, PortableEventDefinition> events) {}

    /** {@code Failure<Type, Data>}: {@code data} is null when absent. */
    public record Failure(String type, String message, Object data) {}

    /** {@code SystemError["type"]}: the reserved failure types raised by the RPC layer itself. */
    public static final List<String> SystemErrorTypes = List.of(
        "rpc.unavailable", "rpc.method_not_found", "rpc.invalid_input", "rpc.invalid_output", "rpc.internal");

    public static Definition define(Definition definition) {
        String reserved = null;
        outer:
        for (Method method : definition.methods().values()) {
            if (method.errors() == null) continue;
            for (String name : method.errors().keySet()) {
                if (name.startsWith("rpc.")) {
                    reserved = name;
                    break outer;
                }
            }
        }
        if (reserved != null) throw new RuntimeException("RPC error names starting with \"rpc.\" are reserved: " + reserved);
        return definition;
    }
}
