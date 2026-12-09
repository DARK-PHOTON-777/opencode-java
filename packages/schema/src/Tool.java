package opencode.schema;

import effect4j.Effect;
import effect4j.Exit;
import effect4j.Schema;
import effect4j.UninterruptibleMask;
import effect4j.schema.Rec;
import effect4j.schema.TaggedErr;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Upstream {@code export * as Tool from "./tool.js"}.
 *
 * Type-only upstream declarations map as follows: {@code Metadata} is a {@code Map<String,Object>}; a
 * {@code ValueSchema} (Effect codec, StandardSchema or JSON Schema) is an {@code Object}, in Java either an
 * {@link effect4j.Schema} or a JSON Schema {@code Map}; {@code Execute} is {@link Execute}; {@code Idempotent} and
 * {@code Durable} are {@link IdempotentExecute} and {@link DurableExecute} (the JS symbol keys become wrapper classes).
 * The tagged errors are the {@link #Error} and {@link #RegistrationError} schemas; build instances with
 * {@link #error} and {@link #registrationError}.
 */
public final class Tool {
    private Tool() {}

    private static final Schema<String> field = Schema.optionalKey(Schema.string());

    /**
     * Optional wire encoding of a tool's single required string field. Execution still receives the object.
     *
     * {@code field} names that required string field, so the tool can have other parameters. Models that take raw text
     * then set those on an optional first line, which the AI package describes and parses; the format constrains the
     * rest.
     */
    public static final Schema<Object> Freeform = Schema.<Object>union(
            Schema.struct("type", Schema.literal("text"), "field", field),
            Schema.struct("type", Schema.literal("regex"), "pattern", Schema.string(), "field", field),
            Schema.struct("type", Schema.literal("lark"), "grammar", Schema.string(), "field", field))
        .annotate("identifier", "Tool.Freeform");

    public static final Schema<Object> FreeformFormat = freeformFormat();

    private static Schema<Object> freeformFormat() {
        List<Object> literals = new ArrayList<>();
        for (Schema<?> member : Freeform.members()) {
            literals.addAll(((Schema<?>) member.fields().get("type")).literals());
        }
        return Schema.literals(literals).annotate("identifier", "Tool.FreeformFormat");
    }

    /** {@code Tool.CallID}: branded string. */
    public static final Schema<String> CallID = Schema.<String>string().branded("Tool.CallID");

    /** {@code Tool.RegistrationError} (tag {@code Tool.RegistrationError}). */
    public static final Schema<TaggedErr> RegistrationError = Schema.taggedError(
        "Tool.RegistrationError", Schema.fields("name", Schema.string(), "message", Schema.string()));

    public static TaggedErr registrationError(String name, String message) {
        return new TaggedErr("Tool.RegistrationError", Rec.of("_tag", "Tool.RegistrationError", "name", name, "message", message), null);
    }

    /** {@code Tool.Error} (tag {@code Tool.Error}). */
    public static final Schema<TaggedErr> Error = Schema.taggedError(
        "Tool.Error",
        Schema.fields(
            "message", Schema.string(),
            "error", Schema.optional(Schema.defect()),
            "metadata", Schema.optional(Schema.record(Schema.string(), Schema.unknown()))));

    public static TaggedErr error(String message) {
        return new TaggedErr("Tool.Error", Rec.of("_tag", "Tool.Error", "message", message), null);
    }

    public static TaggedErr error(String message, Throwable cause, Map<String, Object> metadata) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("_tag", "Tool.Error");
        m.put("message", message);
        if (cause != null) m.put("error", cause);
        if (metadata != null) m.put("metadata", metadata);
        return new TaggedErr("Tool.Error", new Rec(m), null);
    }

    /**
     * Context of a call. {@code cancel} completes when the user asks the call to stop (null when absent);
     * {@code codemode} is true inside Code Mode; {@code automation} is the id of the automation making the call (null
     * when absent); {@code tool} calls other tools from inside this one.
     */
    public record Context(
        String sessionID,
        String agent,
        String messageID,
        String id,
        Function<Map<String, Object>, Effect<Void, Object>> progress,
        Effect<Void, Object> cancel,
        Boolean codemode,
        String automation,
        Calls tool) {}

    /** {@code Tool.Calls}: calls another registered tool as part of this call; fails with the tool's error. */
    @FunctionalInterface
    public interface Calls {
        Effect<Result, TaggedErr> call(String name, Object input);
    }

    public record Namespace(String name, String description) {}

    /**
     * {@code Tool.Options}: {@code codemode} is null, a Boolean, or a {@link Codemode}; {@code pinned} is deprecated
     * (use {@code codemode.pinned}).
     */
    public record Options(String namespace, String permission, Object codemode, Boolean pinned) {}

    /** The object form of {@code Options.codemode}. {@code idempotent}: safe to interrupt at a suspend and run again. */
    public record Codemode(Boolean pinned, String description, Object input, Object output, Boolean idempotent) {}

    public record TextContent(String text) implements Schema.Codec {
        public String type() { return "text"; }
    }

    public record FileContent(String uri, String mime, String name) implements Schema.Codec {
        public String type() { return "file"; }
    }

    public static final Schema<Rec> TextContent = Schema.struct(
            "type", Schema.literal("text"),
            "text", Schema.string())
        .annotate("identifier", "Tool.TextContent");

    public static final Schema<Rec> FileContent = Schema.struct(
            "type", Schema.literal("file"),
            "uri", Schema.string(),
            "mime", Schema.string(),
            "name", Schema.optional(Schema.string()))
        .annotate("identifier", "Tool.FileContent");

    public static final Schema<Object> Content = Schema.<Object>union(TextContent, FileContent)
        .asTaggedUnion("type")
        .annotate("identifier", "Tool.Content");

    /** Result of a call. {@code content} is a String or a List of {@link #Content} values; all fields nullable. */
    public record Result(Object output, Object content, Map<String, Object> metadata) {}

    /** {@code Tool.Info}: the registered definition of a tool (nullable: freeform, output, options). */
    public record Info(
        String name,
        Object input,
        Rec freeform,
        String description,
        Execute execute,
        Object output,
        Options options) {}

    /** What a tool runs for a call. */
    @FunctionalInterface
    public interface Execute {
        Effect<Result, TaggedErr> execute(Object input, Context context);
    }

    /** An execute safe to interrupt at a Code Mode suspend and run again on resume with the same key. */
    public static final class IdempotentExecute implements Execute {
        private final Execute execute;

        IdempotentExecute(Execute execute) {
            this.execute = execute;
        }

        @Override
        public Effect<Result, TaggedErr> execute(Object input, Context context) {
            return execute.execute(input, context);
        }
    }

    /**
     * The phases of a durable tool call. {@code start} begins the work and returns JSON data holding everything
     * {@code wait} and {@code cancel} need, even in a fresh process; {@code wait} settles it; {@code cancel} stops it
     * when the call is really aborted.
     */
    public interface DurableOptions {
        Effect<Object, TaggedErr> start(Object input, Context context);

        Effect<Result, TaggedErr> wait(Object data, Context context);

        Effect<Void, TaggedErr> cancel(Object data, Context context);
    }

    /** An execute whose work survives a Code Mode suspend and reconnects through its JSON data. */
    public static final class DurableExecute implements Execute {
        private final DurableOptions options;

        DurableExecute(DurableOptions options) {
            this.options = options;
        }

        public DurableOptions options() {
            return options;
        }

        @Override
        @SuppressWarnings({"unchecked", "rawtypes"})
        public Effect<Result, TaggedErr> execute(Object input, Context context) {
            // Nothing between start returning and wait running can be interrupted, so started work is always waited on
            // or cancelled.
            return UninterruptibleMask.uninterruptibleMask(restore ->
                restore.apply(Effect.<Object, TaggedErr>suspend(() -> options.start(input, context))).flatMap(data ->
                    restore.apply(Effect.<Result, TaggedErr>suspend(() -> options.wait(data, context)))
                        .onExit(exit -> {
                            if (exit.isSuccess()) return Effect.<Object>void_();
                            // Effect.ignoreCause(Effect.suspend(cancel))
                            Effect<Void, Object> ignoreCause = ctx -> {
                                try {
                                    options.cancel(data, context).runExit(ctx);
                                } catch (RuntimeException ignored) {
                                    // ignored
                                }
                                return Exit.succeed(null);
                            };
                            return ignoreCause;
                        })));
        }
    }

    /** Direct calls run {@code execute}; a Code Mode call may be interrupted at a suspend and run again on resume. */
    public static Execute idempotent(Execute execute) {
        if (durablePhases(execute) != null) throw new RuntimeException("A durable execute can't also be idempotent");
        return new IdempotentExecute(execute);
    }

    /**
     * A direct call runs {@code start} then {@code wait} in the same process, and {@code cancel} when {@code wait}
     * fails, dies or is interrupted after {@code start} returned. A Code Mode call runs the phases durably: a suspend
     * detaches the work, and resume waits on it again.
     */
    public static Execute durable(DurableOptions options) {
        return new DurableExecute(options);
    }

    public static boolean isIdempotent(Object execute) {
        return execute instanceof IdempotentExecute;
    }

    /** The phases of a durable execute, or null for any other. */
    public static DurableOptions durablePhases(Object execute) {
        return execute instanceof DurableExecute d ? d.options() : null;
    }
}
