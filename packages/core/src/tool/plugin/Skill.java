package opencode.core.tool.plugin;

import effect4j.Eff;
import effect4j.Effect;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import opencode.ai.Tool;
import opencode.core.FileAccess;
import opencode.core.Permission;
import opencode.core.plugin.Context;
import opencode.core.tool.Runtime;
import opencode.schema.Skill.Info;

/**
 * Port of core/src/tool/plugin/skill.ts (namespace {@code SkillTool}). The model-facing {@code skill} tool: loads a
 * skill's instructions and file list into the conversation.
 *
 * <p>Upstream {@code Plugin} is {@link #plugin}. The tool's result is {@link Result}: upstream's {@code output} plus the
 * {@code content} and {@code metadata} it also returns. The {@code opencode.ai.Tool} boundary only carries the
 * {@code output} map. Upstream's {@code Skill.Service}, {@code FSUtil.Service} and {@code Permission.Service} are
 * parameters here.
 */
public final class Skill {
    private Skill() {}

    public static final String NAME = "skill";

    /** The model-facing description, verbatim from upstream. */
    public static final String DESCRIPTION = String.join("\n",
            "Load a specialized skill's instructions and resources into the current conversation when the task at hand matches its description.",
            "",
            "The skill ID must match an available skill or a skill explicitly referenced by the user.");

    /** Upstream {@code Input} as a JSON Schema (no Effect-to-JSON-Schema generator in the Java port). */
    public static final Map<String, Object> INPUT_SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of("id", Map.of(
                    "type", "string",
                    "description", "The ID of an available skill or a skill explicitly referenced by the user")),
            "required", List.of("id"),
            "additionalProperties", false);

    /** Upstream {@code Output} as a JSON Schema. */
    public static final Map<String, Object> OUTPUT_SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of(
                    "directory", Map.of("type", "string"),
                    "content", Map.of("type", "string")),
            "required", List.of("directory", "content"),
            "additionalProperties", false);

    /** Upstream {@code Input.Type}. */
    public record Input(String id) {
        /** Reads the decoded JSON object a tool call carries (no validation, see the deviations). */
        public static Input from(Object value) {
            Map<?, ?> map = (Map<?, ?>) value;
            return new Input((String) map.get("id"));
        }
    }

    /** Upstream {@code Output.Type}. */
    public record Output(String directory, String content) {}

    /** Upstream result: {@code output}, {@code content} (the model text) and {@code metadata}. */
    public record Result(Output output, String content, String name) {
        /** Upstream {@code metadata: { name, directory }}. */
        public Map<String, Object> metadata() {
            return Map.of("name", name, "directory", output.directory());
        }
    }

    /** Upstream {@code toModelOutput} re-export. */
    public static String toModelOutput(Info skill, List<String> files) {
        return opencode.core.Skill.toModelOutput(skill, files);
    }

    /** Upstream {@code unableToLoad(name, error?)}: the tool failure with its cause kept. */
    private static Runtime.Failure unableToLoad(String name, Object error) {
        return new Runtime.Failure("Unable to load skill " + name, error);
    }

    /**
     * Upstream {@code execute}: resolves the skill, asks for {@code skill} permission for its approval patterns, then
     * prepares its output. Every failure is {@code Unable to load skill <id>} with the cause kept.
     */
    public static Effect<Result, Object> execute(opencode.core.Skill.Service skills,
            opencode.core.Skill.Scanner scanner, Permission.Service permission, Input input,
            FileAccess.Invocation context) {
        return Eff.<Result, Object>gen(() -> {
            Info skill = Eff.await(skills.resolve(input.id())
                    .mapError(error -> (Object) unableToLoad(input.id(), error)));
            if (skill == null) throw new Eff.Failed(unableToLoad(input.id(), null));
            try {
                opencode.core.Skill.Approval approval = Eff.await(skills.approval(skill.id()));
                Eff.await(permission.assertPermission(Permission.request(context, NAME, approval.resources(),
                        approval.save(), Map.of())));
                String instructions = Eff.await(skills.instructions(skill.id()));
                List<String> files = Eff.await(skills.files(skill.id()));
                Info withContent = new Info(skill.id(), skill.name(), skill.description(), skill.autoinvoke(),
                        skill.path(), instructions);
                opencode.core.Skill.Prepared prepared = Eff.await(
                        opencode.core.Skill.prepare(scanner, withContent, files));
                return new Result(new Output(prepared.directory(), prepared.output()), prepared.output(),
                        skill.name());
            } catch (Eff.Failed failed) {
                throw new Eff.Failed(unableToLoad(input.id(), failed.error()));
            }
        });
    }

    /**
     * The tool as the opencode.ai runtime runs it. The result is the upstream {@code output} object; a failure carries the
     * settled message ({@link Runtime#settleError}).
     */
    public static Tool tool(opencode.core.Skill.Service skills, opencode.core.Skill.Scanner scanner,
            Permission.Service permission, Function<Tool.ToolCallContext, FileAccess.Invocation> invocation) {
        return Tool.tool(NAME, DESCRIPTION, INPUT_SCHEMA, OUTPUT_SCHEMA,
                (input, context) -> execute(skills, scanner, permission, Input.from(input), invocation.apply(context))
                        .map(result -> (Object) Map.of(
                                "directory", result.output().directory(),
                                "content", result.output().content()))
                        .mapError(error -> new Tool.ToolFailure(Runtime.settleError(error).message())),
                null, null);
    }

    /**
     * Upstream {@code Plugin}: registers the skill tool with the host. Codemode is off for this tool and no permission name
     * is given. Defects are not expected from registration, so they die.
     */
    public static Effect<Void, Object> plugin(Context ctx, opencode.core.Skill.Service skills,
            opencode.core.Skill.Scanner scanner, Permission.Service permission,
            Function<Tool.ToolCallContext, FileAccess.Invocation> invocation) {
        return ctx.tool().transform(editor -> editor.add(
                        tool(skills, scanner, permission, invocation),
                        new Context.Options(Boolean.FALSE, null)))
                .orDie();
    }
}
