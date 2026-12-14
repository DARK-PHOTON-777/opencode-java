package opencode.core;

import static effect4j.test.Expect.expect;

import effect4j.Effect;
import effect4j.test.T;
import effect4j.test.Tmp;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import opencode.core.FileAccess.Invocation;
import opencode.core.FileAccess.Location;
import opencode.core.FileAccess.Target;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Port of core/test/file-access.test.ts. Requests are recorded by a fake {@link Permission.Service}; the files are the
 * disk-backed {@link SearchFiles}.
 */
final class FileAccessTest {
    static final Invocation INVOCATION = new Invocation("ses_file_access", "call-read", "agent_test", "msg_test");

    /** Records every assert; fails with a BlockedError for the denied action, as the permission layer would. */
    static final class Recording implements Permission.Service {
        final List<Permission.AssertInput> requests = new ArrayList<>();
        final String denied;

        Recording(String denied) {
            this.denied = denied;
        }

        @Override
        public Effect<Void, Object> assertPermission(Permission.AssertInput input) {
            return Effect.suspend(() -> {
                requests.add(input);
                if (input.action().equals(denied)) {
                    return Effect.fail(new Permission.BlockedError(List.of(), input.action(), input.resources()));
                }
                return Effect.succeed(null);
            });
        }

        @Override
        public Effect<Boolean, Object> allows(Permission.AssertInput input) {
            return Effect.succeed(false);
        }

        List<String> actions() {
            return requests.stream().map(Permission.AssertInput::action).toList();
        }
    }

    static String slash(String file) {
        return file.replace('\\', '/');
    }

    static FileAccess.Service access(Tmp.Dir directory, Recording permission) {
        return new FileAccess.Live(new SearchFiles(), new Location(directory.str(), directory.str()), permission);
    }

    static void expectSource(Permission.AssertInput request) {
        expect(request.sessionID()).toBe(INVOCATION.sessionID());
        expect(request.agent()).toBe(INVOCATION.agent());
        expect(request.messageID()).toBe(INVOCATION.messageID());
        expect(request.callID()).toBe(INVOCATION.callID());
    }

    @Test
    @DisplayName("FileAccess.authorizeRead > returns an absolute target and preserves invocation identity on the read assertion")
    void returnsAbsoluteTarget() {
        try (Tmp.Dir dir = Tmp.dir()) {
            Recording permission = new Recording(null);
            FileAccess.Service access = access(dir, permission);
            Target target = T.run(access.authorizeRead("src/../README.md", INVOCATION, null));

            expect(target.absolute()).toBe(Path.of(dir.str(), "README.md").toString());
            expect(target.externalDirectory()).toBeNull();
            expect(permission.requests).toHaveLength(1);
            Permission.AssertInput request = permission.requests.get(0);
            expect(request.action()).toBe("read");
            expect(request.resources()).toEqual(List.of("README.md"));
            expect(request.save()).toEqual(List.of("*"));
            expect(request.metadata()).toBeNull();
            expectSource(request);
        }
    }

    @Test
    @DisplayName("FileAccess.authorizeRead > authorizes an external directory before the file's read rules")
    void authorizesExternalBeforeRead() {
        try (Tmp.Dir dir = Tmp.dir()) {
            Recording permission = new Recording(null);
            Target target = T.run(access(dir, permission).authorizeRead("../notes.txt", INVOCATION, null));

            expect(permission.actions()).toEqual(List.of("external_directory", "read"));
            expect(permission.requests.get(0).resources()).toEqual(List.of(slash(
                    Path.of(target.absolute()).getParent().resolve("*").toString())));
            expect(permission.requests.get(1).resources()).toEqual(List.of(slash(target.absolute())));
            for (Permission.AssertInput request : permission.requests) expectSource(request);
        }
    }

    @Test
    @DisplayName("FileAccess.authorizeRead > propagates external_directory denial without continuing authorization")
    void propagatesExternalDenial() {
        try (Tmp.Dir dir = Tmp.dir()) {
            Recording permission = new Recording("external_directory");
            Object error = T.fail(access(dir, permission).authorizeRead("../notes.txt", INVOCATION, null));
            expect(error).toBeInstanceOf(Permission.BlockedError.class);
            expect(permission.actions()).toEqual(List.of("external_directory"));
        }
    }

    @Test
    @DisplayName("FileAccess.authorizeRead > propagates read denial without continuing authorization")
    void propagatesReadDenial() {
        try (Tmp.Dir dir = Tmp.dir()) {
            Recording permission = new Recording("read");
            Object error = T.fail(access(dir, permission).authorizeRead("../notes.txt", INVOCATION, null));
            expect(error).toBeInstanceOf(Permission.BlockedError.class);
            expect(permission.actions()).toEqual(List.of("external_directory", "read"));
        }
    }

    @Test
    @DisplayName("FileAccess.authorizeRead > reuses a sibling's directory approval only for the supplied recovery call")
    void reusesSiblingApproval() {
        try (Tmp.Dir dir = Tmp.dir()) {
            Recording permission = new Recording(null);
            FileAccess.Service access = access(dir, permission);
            Target requested = T.run(access.authorizeRead("../report final.txt", INVOCATION, null));
            Target recovered = T.run(access.authorizeRead("../report final.txt", INVOCATION, requested));
            T.run(access.authorizeRead("../notes.txt", INVOCATION, null));

            expect(permission.actions()).toEqual(List.of("external_directory", "read", "read", "external_directory", "read"));
            expect(permission.requests.get(2).resources()).toEqual(List.of(slash(recovered.absolute())));
        }
    }

    @Test
    @DisplayName("FileAccess.authorizeRead > checks the external directory for a target that is not a sibling")
    void checksExternalForNonSibling() {
        try (Tmp.Dir dir = Tmp.dir()) {
            Recording permission = new Recording(null);
            FileAccess.Service access = access(dir, permission);
            Target requested = T.run(access.authorizeRead("README.md", INVOCATION, null));
            T.run(access.authorizeRead("../notes.txt", INVOCATION, requested));
            expect(permission.actions()).toEqual(List.of("read", "external_directory", "read"));
        }
    }

    @Test
    @DisplayName("FileAccess.authorizeRead > batches external resources in first-seen order and preserves broader repository saves")
    void batchesExternalResources() throws IOException {
        try (Tmp.Dir external = Tmp.dir()) {
            Path git = external.path.resolve("git");
            Path hg = external.path.resolve("hg");
            Files.createDirectories(git.resolve(".git"));
            Files.createDirectories(git.resolve("nested"));
            Files.createDirectories(hg.resolve(".hg"));
            Files.createDirectories(hg.resolve("nested"));
            try (Tmp.Dir project = Tmp.dir()) {
                Recording permission = new Recording(null);
                FileAccess.Service access = access(project, permission);
                Target first = T.run(access.resolve(git.resolve("nested/a.txt").toString(), "file"));
                Target second = T.run(access.resolve(git.resolve("nested/b.txt").toString(), "file"));
                Target third = T.run(access.resolve(hg.resolve("nested/c.txt").toString(), "file"));
                Target internal = T.run(access.resolve("README.md", null));
                Map<String, Object> metadata = Map.of("filepath", first.absolute(),
                        "parentDir", Path.of(first.absolute()).getParent().toString());

                T.run(access.authorizeExternal(List.of(first, internal, second, third, first), INVOCATION, metadata));

                expect(permission.requests).toHaveLength(1);
                Permission.AssertInput request = permission.requests.get(0);
                expect(request.action()).toBe("external_directory");
                expect(request.resources()).toEqual(List.of(slash(git.resolve("nested/*").toString()),
                        slash(hg.resolve("nested/*").toString())));
                expect(request.save()).toEqual(List.of(slash(git.resolve("*").toString()), slash(hg.resolve("*").toString())));
                expect(request.metadata()).toEqual(metadata);
                expectSource(request);

                T.run(access.authorizeExternal(List.of(internal), INVOCATION));
                expect(permission.requests).toHaveLength(1);
                T.run(access.authorizeExternal(List.of(second), INVOCATION));
                expect(permission.requests).toHaveLength(2);
                expect(permission.requests.get(1).resources()).toEqual(List.of(slash(git.resolve("nested/*").toString())));
                expect(permission.requests.get(1).metadata()).toBeNull();
            }
        }
    }

    @Test
    @Disabled("needs: paired machines (a machine worker serving remote stat RPCs and its working directory), not ported")
    @DisplayName("FileAccess.resolve > skips remote stat RPCs when resolving inside a paired machine's working directory")
    void skipsRemoteStatRpcs() {}
}
