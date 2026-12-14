package opencode.core.plugin;

import effect4j.Effect;
import java.util.function.Consumer;
import opencode.ai.Tool;

/**
 * STAND-IN for the plugin host {@code Context} (upstream {@code @opencode/plugin/effect/plugin}, which lives in
 * packages/plugin, not core). Only {@code ctx.tool.transform(editor => editor.add(...))} is declared.
 */
public interface Context {
    /** Upstream {@code ctx.tool}. */
    ToolHost tool();

    interface ToolHost {
        /** Upstream {@code ctx.tool.transform(fn)}. */
        Effect<Void, Object> transform(Consumer<Editor> fn);
    }

    interface Editor {
        /** Upstream {@code editor.add({ name, options, description, input, output, execute })}. */
        void add(Tool tool, Options options);
    }

    /** Upstream tool {@code options}: the codemode entry (false or {@link Codemode}) and the permission name. */
    record Options(Object codemode, String permission) {}

    /** Upstream {@code { pinned, description }} codemode object. */
    record Codemode(boolean pinned, String description, boolean idempotent) {
        /** Upstream {@code { pinned, description }} without the optional {@code idempotent} flag. */
        public Codemode(boolean pinned, String description) {
            this(pinned, description, false);
        }
    }
}
