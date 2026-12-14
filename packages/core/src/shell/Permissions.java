package opencode.core.shell;

import effect4j.Effect;
import effect4j.Exit;
import effect4j.Tagged;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import opencode.core.FileAccess;
import opencode.core.permission.Policy;

/**
 * Port of shell/permissions.ts ({@code export * as ShellPermissions}): the permission requests a shell command needs.
 *
 * <p>Stand-ins and differences (see port/status/m13-shell.md): upstream's {@code FileAccess.externalDirectoryRequest}
 * lives in file-access.ts, which is not in the stand-in, so {@link #externalDirectoryRequest} is defined here. It asks
 * for {@code <dir>/*} of each target outside {@code root} (upstream: outside the project root). Upstream's
 * {@code access.resolve({ path, base, kind })} takes a base; the stand-in takes an absolute path, so directory
 * operands are joined to the working directory here. Upstream's {@code Global.Path.home} is supplied by the caller
 * as {@link Input#home}.
 */
public final class Permissions {
    private Permissions() {}

    /** Upstream {@code UnverifiableError}: a command the scanner cannot analyze while a shell deny rule exists. */
    public record UnverifiableError(String reason) implements Tagged {
        @Override
        public String _tag() {
            return "ShellPermissions.UnverifiableError";
        }

        public String message() {
            return "Portable shell scanner cannot analyze command: " + reason + ". A shell deny rule is configured and "
                    + "the command cannot be checked against it; rewrite it without eval or other dynamic execution.";
        }
    }

    /**
     * One permission request. {@code save} is null for "never save", {@code metadata} null when absent. Mirrors the
     * upstream object spread into {@code permission.assert}.
     */
    public record Request(String action, List<String> resources, List<String> save, Map<String, Object> metadata) {}

    /**
     * Upstream {@code requests(access, input)}. {@code root} is the directory external paths are measured against
     * (null: the target's own path). {@code home} is the server's home directory (for {@code ~} on a local target).
     */
    public record Input(String command, String program, FileAccess.Target target, boolean once,
            Effect<Policy.Value, Object> policy, String root, String home) {}

    /** Upstream {@code requests}: the requests to assert, in order, or an {@link UnverifiableError}. */
    public static Effect<List<Request>, Object> requests(FileAccess.Service access, Input input) {
        boolean local = FileAccess.Environment.LOCAL_ID.equals(input.target().environment().id());
        Parse.Options options = new Parse.Options(input.home(), !local, null);
        return Parse.scan(input.command(), input.program(), input.target().absolute(), options).exit()
                .flatMap(exit -> {
                    if (exit instanceof Exit.Failure<Parse.Result, Parse.OpaqueError> f)
                        return unparsed(input, f.error());
                    Parse.Result parsed = ((Exit.Success<Parse.Result, Parse.OpaqueError>) exit).value();
                    return directories(access, input, parsed.directories()).map(directories -> {
                        List<FileAccess.Target> targets = new ArrayList<>();
                        targets.add(input.target());
                        targets.addAll(directories);
                        Request external = externalDirectoryRequest(targets, input.root());
                        Request command = null;
                        if (!parsed.commands().isEmpty() || input.once()) {
                            List<String> resources = parsed.commands().isEmpty()
                                    ? List.of(input.command())
                                    : parsed.commands().stream().map(Parse.Command::resource).toList();
                            List<String> save = parsed.commands().isEmpty() ? null
                                    : parsed.commands().stream().map(Parse.Command::save).toList();
                            command = new Request("shell", resources, save, null);
                        }
                        return withSave(Arrays.asList(external, command), input.once());
                    });
                });
    }

    /** Upstream's failure branch: deny rules make an unanalyzable command an error; otherwise it asks for any directory. */
    private static Effect<List<Request>, Object> unparsed(Input input, Parse.OpaqueError error) {
        return input.policy().flatMap(policy -> {
            if (Policy.hasDeny(policy, "shell")) return Effect.<List<Request>, Object>fail(new UnverifiableError(error.reason()));
            // An unanalyzed command may reach any directory, so only rules allowing every directory settle it, and approval
            // is never saved as a pattern.
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("reason", error.reason());
            return Effect.<List<Request>, Object>succeed(List.of(
                    new Request("external_directory", List.of("*"), null, null),
                    new Request("shell", List.of(input.command()), null, metadata)));
        });
    }

    /** Resolves each directory operand against the working directory, on the same machine. */
    private static Effect<List<FileAccess.Target>, Object> directories(FileAccess.Service access, Input input,
            List<String> directories) {
        return Effect.forEach(directories, dir -> {
            String abs = Paths.get(input.target().absolute()).resolve(dir).normalize().toString();
            return access.resolve(abs, "directory");
        });
    }

    private static List<Request> withSave(List<Request> requests, boolean once) {
        List<Request> out = new ArrayList<>();
        for (Request r : requests) {
            if (r == null) continue;
            out.add(new Request(r.action(), r.resources(), once ? null : r.save(), r.metadata()));
        }
        return out;
    }

    /**
     * Stand-in for upstream {@code FileAccess.externalDirectoryRequest(targets)}: one {@code external_directory} request
     * for the directories of the targets outside {@code root}, or null when all are inside it.
     */
    static Request externalDirectoryRequest(List<FileAccess.Target> targets, String root) {
        List<String> resources = new ArrayList<>();
        for (FileAccess.Target t : targets) {
            String base = root != null ? root : t.absolute();
            Path baseAbs = Paths.get(base).normalize();
            Path target = Paths.get(t.absolute()).normalize();
            if (!target.startsWith(baseAbs)) {
                String dir = target.getParent() != null ? target.getParent().toString() : target.toString();
                String pattern = Paths.get(dir, "*").toString().replace('\\', '/');
                if (!resources.contains(pattern)) resources.add(pattern);
            }
        }
        return resources.isEmpty() ? null : new Request("external_directory", resources, null, null);
    }
}
