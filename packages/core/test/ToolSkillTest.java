package opencode.core;

import static effect4j.test.Expect.expect;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.test.T;
import effect4j.test.Tmp;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import opencode.ai.Tool;
import opencode.core.FileAccess;
import opencode.core.Skill.Approval;
import opencode.core.Skill.Service;
import opencode.core.tool.Runtime;
import opencode.core.tool.plugin.Skill.Input;
import opencode.core.tool.plugin.Skill.Result;
import opencode.schema.Skill.Info;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import opencode.util.Glob;

/**
 * Port of core/test/tool-skill.test.ts ({@code describe("SkillTool")}).
 *
 * <p>The upstream harness runs the tool through the tool registry, the policy plugin and the Location layers. Here the
 * tool is run through {@code opencode.core.tool.plugin.Skill.execute} (the registry and {@code executeTool} are not
 * ported), with a fake {@link Service} and a fake {@link Permission.Service}. The organization-policy case is
 * {@code @Disabled}.
 */
@DisplayName("SkillTool")
public final class ToolSkillTest {

    static final String SESSION = "ses_skill_tool_test";

    /** A settled call, shaped like upstream's {@code status: completed | error} result. */
    record Settled(String status, Result result, String errorType, String errorMessage) {}

    /** Upstream {@code executeTool}: runs the effect and settles it. A permission settlement is {@code permission.rejected}. */
    static Settled settle(Effect<Result, Object> effect) {
        Exit<Result, Object> exit = T.exit(effect);
        return switch (exit) {
            case Exit.Success<Result, Object> success -> new Settled("completed", success.value(), null, null);
            case Exit.Failure<Result, Object> failure -> {
                Object error = failure.error();
                Runtime.Failure settled = Runtime.settleError(error);
                String type = Runtime.findSettlement(error) != null ? "permission.rejected" : "tool.execution";
                yield new Settled("error", null, type, settled.message());
            }
            case Exit.Die<Result, Object> die -> throw new AssertionError(die.defect());
        };
    }

    /** A skill service over a catalog; the operations this tool does not use fail as defects. */
    static Service catalog(java.util.function.Supplier<List<Info>> skills) {
        return new Service() {
            private Info find(String id) {
                return skills.get().stream().filter(skill -> skill.id().equals(id)).findFirst().orElse(null);
            }

            private <A> Effect<A, Object> unused(String name) {
                return Effect.die(new UnsupportedOperationException("unused: " + name));
            }

            @Override
            public Effect<Info, Object> get(String id) {
                return Effect.sync(() -> find(id));
            }

            @Override
            public Effect<String, Object> content(String id) {
                return unused("content");
            }

            @Override
            public Effect<List<String>, Object> files(String id) {
                return Effect.sync(() -> null);
            }

            @Override
            public Effect<byte[], Object> read(String id, String file) {
                return unused("read");
            }

            @Override
            public Effect<List<Info>, Object> list() {
                return Effect.sync(skills::get);
            }

            @Override
            public Effect<Info, Object> resolve(String id) {
                return Effect.sync(() -> find(id));
            }

            @Override
            public Effect<Approval, Object> approval(String id) {
                return Effect.succeed(new Approval(List.of(id), List.of(id)));
            }

            @Override
            public Effect<String, Object> instructions(String id) {
                return Effect.sync(() -> {
                    Info skill = find(id);
                    return skill == null ? "" : skill.content();
                });
            }

            @Override
            public Effect<opencode.core.State.Registration, Object> transform(
                    java.util.function.Consumer<Skill.Editor> fn) {
                return unused("transform");
            }

            @Override
            public Effect<Void, Object> reload() {
                return unused("reload");
            }
        };
    }

    /** The real glob scanner the skill tool uses for SKILL.md folders. */
    static final Skill.Scanner SCANNER = (pattern, options) -> Effect.sync(() -> Glob.scan(pattern, options));

    static Info info(String id, String name, String description, String path, String content) {
        return new Info(id, name, description, null, path, content);
    }

    @Test
    @Disabled("needs: packages/core/test/fixture/policy.ts (registerIntegrationPolicy, setOrganizationPolicy), "
            + "packages/core/src/config/plugin/policy.ts, packages/core/src/tool/registry (executeTool)")
    @DisplayName("refuses a policy-blocked skill before authorization or content preparation")
    void refusesAPolicyBlockedSkillBeforeAuthorizationOrContentPreparation() {
        // Upstream blocks the skill through the organization policy plugin and the tool registry; not ported.
    }

    @Test
    @DisplayName("lists available skills, authorizes the selected ID, and loads model-facing content")
    void listsAvailableSkillsAuthorizesTheSelectedIDAndLoadsModelFacingContent() {
        T.live(() -> {
            try (Tmp.Dir tmp = Tmp.dir()) {
                Path directory = tmp.path.resolve("effect");
                Path location = directory.resolve("SKILL.md");
                Path reference = directory.resolve("reference.md");
                Files.createDirectories(directory);
                Files.writeString(location, "unused");
                Files.writeString(reference, "reference");

                Info info = info("effect", "Effect", "Use Effect", location.toString(), "# Effect\n\nGuidance");
                List<Info> current = new ArrayList<>(List.of(info));
                List<Permission.AssertInput> assertions = new ArrayList<>();
                boolean[] deny = {false};
                Permission.Service permission = new Permission.Service() {
                    @Override
                    public Effect<Void, Object> assertPermission(Permission.AssertInput input) {
                        return Effect.<Void, Object>suspend(() -> {
                            assertions.add(input);
                            if (deny[0]) {
                                return Effect.fail(new Permission.BlockedError(List.of(), input.action(),
                                        input.resources(), "Blocked by Acme's policy"));
                            }
                            return Effect.succeed(null);
                        });
                    }

                    @Override
                    public Effect<Boolean, Object> allows(Permission.AssertInput input) {
                        return Effect.succeed(true);
                    }
                };
                Service skills = catalog(() -> current);

                Tool tool = opencode.core.tool.plugin.Skill.tool(skills, SCANNER, permission,
                        context -> new FileAccess.Invocation(SESSION, context.id()));
                expect(tool.name()).toBe("skill");
                expect(tool.description()).toBe(opencode.core.tool.plugin.Skill.DESCRIPTION);

                Result first = Eff.await(opencode.core.tool.plugin.Skill.execute(skills, SCANNER, permission,
                        new Input("effect"), new FileAccess.Invocation(SESSION, "call-skill")));
                expect(first.content()).toBe(Skill.toModelOutput(info, List.of(reference.toString())));
                expect(Skill.toModelOutput(info, List.of(reference.toString())))
                        .toContain("Base directory for this skill: " + directory);

                Result overflow = Eff.await(opencode.core.tool.plugin.Skill.execute(skills, SCANNER, permission,
                        new Input("effect"), new FileAccess.Invocation(SESSION, "call-skill-overflow")));
                expect(overflow.output()).toEqual(new opencode.core.tool.plugin.Skill.Output(directory.toString(),
                        Skill.toModelOutput(info, List.of(reference.toString()))));
                expect(overflow.content()).toBe(Skill.toModelOutput(info, List.of(reference.toString())));
                expect(overflow.metadata()).toEqual(Map.of("name", "Effect", "directory", directory.toString()));
                expect(assertions.size()).toBe(2);
                for (Permission.AssertInput assertion : assertions) {
                    expect(assertion.sessionID()).toBe(SESSION);
                    expect(assertion.action()).toBe("skill");
                    expect(assertion.resources()).toEqual(List.of("effect"));
                    expect(assertion.save()).toEqual(List.of("effect"));
                }

                Settled missing = settle(opencode.core.tool.plugin.Skill.execute(skills, SCANNER, permission,
                        new Input("missing"), new FileAccess.Invocation(SESSION, "call-missing-skill")));
                expect(missing.status()).toBe("error");
                expect(missing.errorType()).toBe("tool.execution");
                expect(missing.errorMessage()).toBe("Unable to load skill missing");

                deny[0] = true;
                Settled denied = settle(opencode.core.tool.plugin.Skill.execute(skills, SCANNER, permission,
                        new Input("effect"), new FileAccess.Invocation(SESSION, "call-denied-skill")));
                expect(denied.status()).toBe("error");
                expect(denied.errorType()).toBe("permission.rejected");
                expect(denied.errorMessage()).toBe("Blocked by Acme's policy");
                deny[0] = false;

                Info flat = info("public", "Public", "Public guidance", tmp.path.resolve("public.md").toString(),
                        "Public");
                Files.writeString(tmp.path.resolve("public.md"), "public");
                Files.writeString(tmp.path.resolve("secret.md"), "secret");
                current.clear();
                current.add(flat);
                Result plain = Eff.await(opencode.core.tool.plugin.Skill.execute(skills, SCANNER, permission,
                        new Input("public"), new FileAccess.Invocation(SESSION, "call-flat-skill")));
                expect(plain.content()).toBe(Skill.toModelOutput(flat, List.of()));
            }
            return null;
        });
    }
}
