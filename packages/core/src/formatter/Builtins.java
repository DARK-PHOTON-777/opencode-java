package opencode.core.formatter;

import effect4j.Effect;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import opencode.core.util.Which;

/**
 * Port of formatter/builtins.ts. The built-in formatter table: each entry says how to detect its tool and the command
 * to run on a file. {@code enabled} yields the command (a list, with {@code $FILE} as the placeholder) or
 * {@link Boolean#FALSE} when the tool is absent or unconfigured.
 *
 * <p>Stand-ins: the upstream {@code FSUtil}, {@code Npm} and {@code AppProcess} services are the {@link Fs},
 * {@link Npm} and {@link Processes} interfaces below until those batches are ported.
 */
public final class Builtins {
    private Builtins() {}

    /** Upstream {@code Info}. {@code enabled} resolves to a {@code List<String>} command or {@code Boolean.FALSE}. */
    public record Info(String name, Map<String, String> environment, List<String> extensions, Effect<Object, Object> enabled) {}

    /** Upstream {@code FSUtil.Interface} members used here. */
    public interface Fs {
        Effect<List<String>, Object> findUp(String target, String directory, String worktree);

        Effect<Object, Object> readJson(String file);

        Effect<String, Object> readFileString(String file);
    }

    /** Upstream {@code Npm.Interface.which}: a resolved binary path, or null. */
    public interface Npm {
        Effect<String, Object> which(String name);
    }

    /** Upstream {@code AppProcess} output: exit code and stdout. */
    public record ProcessOutput(int exitCode, String stdout) {}

    /** Upstream {@code AppProcess.Interface.run}. */
    public interface Processes {
        Effect<ProcessOutput, Object> run(List<String> command, String cwd);
    }

    /** Upstream {@code make(input)} argument. */
    public record Input(String directory, String worktree, Fs fs, Npm npm, Processes processes, String bin) {}

    // Prettier and Biome format the same web languages.
    private static final List<String> WEB_EXTENSIONS = List.of(
            ".js", ".jsx", ".mjs", ".cjs", ".ts", ".tsx", ".mts", ".cts", ".html", ".htm", ".css", ".scss", ".sass",
            ".less", ".vue", ".svelte", ".json", ".jsonc", ".yaml", ".yml", ".toml", ".xml", ".md", ".mdx", ".graphql",
            ".gql");

    private static final Effect<Object, Object> DISABLED = Effect.succeed(Boolean.FALSE);

    private static Effect<Object, Object> disabledOnFailure(Effect<Object, Object> e) {
        return e.catchAll(error -> DISABLED);
    }

    /** Upstream {@code make}: returns the built-in formatters in table order. */
    public static List<Info> make(Input input) {
        List<Info> out = new ArrayList<>();

        out.add(executable("gofmt", List.of(".go"), List.of("-w", "$FILE"), input));
        out.add(executable("mix", List.of(".ex", ".exs", ".eex", ".heex", ".leex", ".neex", ".sface"),
                List.of("format", "$FILE"), input));

        out.add(new Info("oxfmt", Map.of("BUN_BE_BUN", "1"),
                List.of(".js", ".jsx", ".mjs", ".cjs", ".ts", ".tsx", ".mts", ".cts"),
                disabledOnFailure(findUpPackage(input, "oxfmt", bin -> List.of(bin, "$FILE")))));

        out.add(new Info("prettier", Map.of("BUN_BE_BUN", "1"), WEB_EXTENSIONS,
                disabledOnFailure(findUpPackage(input, "prettier", bin -> List.of(bin, "--write", "$FILE")))));

        out.add(new Info("biome", Map.of("BUN_BE_BUN", "1"), WEB_EXTENSIONS,
                disabledOnFailure(input.fs().findUp("biome.json", input.directory(), input.worktree())
                        .flatMap(a -> input.fs().findUp("biome.jsonc", input.directory(), input.worktree())
                                .flatMap(b -> {
                                    if (a.isEmpty() && b.isEmpty()) return DISABLED;
                                    return input.npm().which("@biomejs/biome").map(bin ->
                                            bin != null ? (Object) List.of(bin, "format", "--write", "$FILE") : Boolean.FALSE);
                                })))));

        out.add(executable("zig", List.of(".zig", ".zon"), List.of("fmt", "$FILE"), input));

        out.add(new Info("clang-format", null,
                List.of(".c", ".cc", ".cpp", ".cxx", ".c++", ".h", ".hh", ".hpp", ".hxx", ".h++", ".ino", ".C", ".H"),
                disabledOnFailure(input.fs().findUp(".clang-format", input.directory(), input.worktree()).flatMap(found -> {
                    if (found.isEmpty()) return DISABLED;
                    String match = findExecutable("clang-format", input);
                    return Effect.succeed(match != null ? (Object) List.of(match, "-i", "$FILE") : Boolean.FALSE);
                }))));

        out.add(executable("ktlint", List.of(".kt", ".kts"), List.of("-F", "$FILE"), input));

        out.add(new Info("ruff", null, List.of(".py", ".pyi"), disabledOnFailure(ruff(input))));

        out.add(new Info("air", null, List.of(".R"), Effect.<Object, Object>sync(() -> airEnabled(input))));

        out.add(new Info("uv", null, List.of(".py", ".pyi"), uvEnabled(input)));

        out.add(executable("rubocop", List.of(".rb", ".rake", ".gemspec", ".ru"), List.of("--autocorrect", "$FILE"), input));
        out.add(executable("standardrb", List.of(".rb", ".rake", ".gemspec", ".ru"), List.of("--fix", "$FILE"), input));
        out.add(executable("htmlbeautifier", List.of(".erb", ".html.erb"), List.of("$FILE"), input));
        out.add(executable("dart", List.of(".dart"), List.of("format", "$FILE"), input));

        out.add(new Info("ocamlformat", null, List.of(".ml", ".mli"), disabledOnFailure(
                input.fs().findUp(".ocamlformat", input.directory(), input.worktree()).flatMap(found -> {
                    if (found.isEmpty()) return DISABLED;
                    String match = findExecutable("ocamlformat", input);
                    return Effect.succeed(match != null ? (Object) List.of(match, "-i", "$FILE") : Boolean.FALSE);
                }))));

        out.add(executable("terraform", List.of(".tf", ".tfvars"), List.of("fmt", "$FILE"), input));
        out.add(executable("latexindent", List.of(".tex"), List.of("-w", "-s", "$FILE"), input));
        out.add(executable("gleam", List.of(".gleam"), List.of("format", "$FILE"), input));
        out.add(executable("shfmt", List.of(".sh", ".bash"), List.of("-w", "$FILE"), input));
        out.add(executable("nixfmt", List.of(".nix"), List.of("$FILE"), input));
        out.add(executable("rustfmt", List.of(".rs"), List.of("$FILE"), input));

        out.add(new Info("pint", null, List.of(".php"), disabledOnFailure(pint(input))));

        out.add(executable("ormolu", List.of(".hs"), List.of("-i", "$FILE"), input));
        out.add(executable("cljfmt", List.of(".clj", ".cljs", ".cljc", ".edn"), List.of("fix", "--quiet", "$FILE"), input));
        out.add(executable("dfmt", List.of(".d"), List.of("-i", "$FILE"), input));
        return out;
    }

    private static Effect<Object, Object> findUpPackage(Input input, String dependency,
            java.util.function.Function<String, List<String>> command) {
        return Effect.<Object, Object>sync(() -> {
            List<String> files = effect4j.Eff.await(input.fs().findUp("package.json", input.directory(), input.worktree()));
            for (String file : files) {
                Object json = effect4j.Eff.await(input.fs().readJson(file));
                if (!hasDependency(json, dependency)) continue;
                String bin = effect4j.Eff.await(input.npm().which(dependency));
                if (bin != null) return command.apply(bin);
            }
            return Boolean.FALSE;
        });
    }

    private static Effect<Object, Object> ruff(Input input) {
        return Effect.<Object, Object>sync(() -> {
            String bin = findExecutable("ruff", input);
            if (bin == null) return Boolean.FALSE;
            for (String config : List.of("pyproject.toml", "ruff.toml", ".ruff.toml")) {
                List<String> found = effect4j.Eff.await(input.fs().findUp(config, input.directory(), input.worktree()));
                if (found.isEmpty()) continue;
                if (!config.equals("pyproject.toml") || readText(input, found.get(0)).contains("[tool.ruff]")) {
                    return List.of(bin, "format", "$FILE");
                }
            }
            for (String dependency : List.of("requirements.txt", "pyproject.toml", "Pipfile")) {
                List<String> found = effect4j.Eff.await(input.fs().findUp(dependency, input.directory(), input.worktree()));
                if (!found.isEmpty() && readText(input, found.get(0)).contains("ruff")) return List.of(bin, "format", "$FILE");
            }
            return Boolean.FALSE;
        });
    }

    private static Object airEnabled(Input input) {
        String bin = findExecutable("air", input);
        if (bin == null) return Boolean.FALSE;
        ProcessOutput output = commandOutput(input, List.of(bin, "--help"));
        if (output == null || output.exitCode() != 0) return Boolean.FALSE;
        String first = output.stdout().split("\n", -1)[0];
        return first.contains("R language") && first.contains("formatter") ? List.of(bin, "format", "$FILE") : Boolean.FALSE;
    }

    private static Effect<Object, Object> uvEnabled(Input input) {
        return Effect.<Object, Object>sync(() -> {
            String bin = findExecutable("uv", input);
            if (bin == null) return Boolean.FALSE;
            ProcessOutput output = commandOutput(input, List.of(bin, "format", "--help"));
            return output != null && output.exitCode() == 0 ? List.of(bin, "format", "--", "$FILE") : Boolean.FALSE;
        });
    }

    private static Effect<Object, Object> pint(Input input) {
        return input.fs().findUp("composer.json", input.directory(), input.worktree()).flatMap(files -> {
            for (String file : files) {
                Object json = effect4j.Eff.await(input.fs().readJson(file));
                if (hasRecordKey(json, "require", "laravel/pint") || hasRecordKey(json, "require-dev", "laravel/pint")) {
                    return Effect.succeed((Object) List.of("./vendor/bin/pint", "$FILE"));
                }
            }
            return Effect.succeed((Object) Boolean.FALSE);
        });
    }

    private static String readText(Input input, String file) {
        try {
            return effect4j.Eff.await(input.fs().readFileString(file));
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static ProcessOutput commandOutput(Input input, List<String> command) {
        try {
            return effect4j.Eff.await(input.processes().run(command, input.directory()));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String findExecutable(String name, Input input) {
        return Which.which(name, null, input.bin());
    }

    private static Info executable(String name, List<String> extensions, List<String> args, Input input) {
        return new Info(name, null, extensions, Effect.<Object, Object>sync(() -> {
            String match = findExecutable(name, input);
            if (match == null) return Boolean.FALSE;
            List<String> command = new ArrayList<>();
            command.add(match);
            command.addAll(args);
            return command;
        }));
    }

    private static boolean hasDependency(Object input, String dependency) {
        return hasRecordKey(input, "dependencies", dependency) || hasRecordKey(input, "devDependencies", dependency);
    }

    private static boolean hasRecordKey(Object input, String field, String key) {
        if (!(input instanceof Map<?, ?> m)) return false;
        return m.get(field) instanceof Map<?, ?> inner && inner.containsKey(key);
    }
}
