package opencode.core;

import static effect4j.test.Expect.*;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.Layer;
import effect4j.test.T;
import effect4j.test.Tmp;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import opencode.core.vcs.Patch;
import opencode.util.AppProcess;
import opencode.util.FsUtil;

/**
 * Mirrors core/test/git.test.ts (20 cases). Runs on the Java ports of the util services it needs (FsUtil,
 * AppProcess); the upstream app-node graph wiring is not ported, so the layers are provided directly.
 */
class GitTest {
    /**
     * Upstream {@code it.live}: runs the body with the Git layer provided, inside a cleanup scope. Git.layer() needs the
     * FSUtil and AppProcess services, which are provided here as the upstream test layer graph does.
     */
    static <A> A live(Eff.Body<A> body) {
        Layer<Object> services = FsUtil.layer().merge(AppProcess.layer());
        return T.live(Effect.provide(Effect.<A, Object>gen(body), Git.layer().provide(services)));
    }

    static Git.Interface service() {
        return Eff.await(Effect.<Git.Interface, Object>service(Git.Service));
    }

    // ------------------------------------------------------------------ fixtures (test/fixture/git.ts, tmpdir.ts, env.ts)

    static final String REPOSITORY_CONFIG = "[core]\n\tfsmonitor = false\n[commit]\n\tgpgsign = false\n"
            + "[user]\n\temail = test@opencode.test\n\tname = Test\n";

    record Exec(int exitCode, String text) {}

    /** Bun's {@code $} with {@code .nothrow()}: runs the command, returns its status and stdout. */
    static Exec exec(String cwd, byte[] stdin, Map<String, String> env, String... args) {
        try {
            ProcessBuilder builder = new ProcessBuilder(args);
            if (cwd != null) builder.directory(new File(cwd));
            if (env != null) builder.environment().putAll(env);
            builder.redirectError(ProcessBuilder.Redirect.DISCARD);
            Process process = builder.start();
            if (stdin != null) {
                process.getOutputStream().write(stdin);
            }
            process.getOutputStream().close();
            byte[] out = process.getInputStream().readAllBytes();
            int code = process.waitFor();
            return new Exec(code, new String(out, StandardCharsets.UTF_8));
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Bun's {@code $} default: a non-zero exit throws. */
    static String sh(String cwd, String... args) {
        Exec result = exec(cwd, null, null, args);
        if (result.exitCode() != 0) throw new IllegalStateException(String.join(" ", args) + " exited " + result.exitCode());
        return result.text();
    }

    static String git(String cwd, String... args) {
        String[] full = new String[args.length + 1];
        full[0] = "git";
        System.arraycopy(args, 0, full, 1, args.length);
        return sh(cwd, full);
    }

    static void initGit(String directory, String... args) {
        List<String> command = new ArrayList<>(List.of("git", "init"));
        command.addAll(Arrays.asList(args));
        command.add(directory);
        sh(null, command.toArray(String[]::new));
        appendFile(Path.of(directory, ".git", "config").toString(), REPOSITORY_CONFIG);
    }

    static void initRepo(String directory) {
        initGit(directory);
        git(directory, "commit", "--allow-empty", "-m", "root");
    }

    /** Bun.write: creates parent directories. */
    static void write(String file, String content) {
        try {
            Path path = Path.of(file);
            if (path.getParent() != null) Files.createDirectories(path.getParent());
            Files.writeString(path, content);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    static void appendFile(String file, String content) {
        try {
            Files.writeString(Path.of(file), content, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    static String read(String file) {
        try {
            return Files.readString(Path.of(file)).replace("\r\n", "\n");
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    static String realpath(String file) {
        try {
            return Path.of(file).toRealPath().toString();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    record RemoteFixture(String root, String source, String remote) {}

    /** Upstream {@code gitRemote}: a bare origin plus a source checkout that pushed one commit to main. */
    static RemoteFixture remoteFixture(String root) {
        String origin = Path.of(root, "origin.git").toString();
        String source = Path.of(root, "source").toString();
        String remote = Path.of(origin).toUri().toString();
        git(root, "init", "--bare", origin);
        initGit(source);
        write(Path.of(source, "README.md").toString(), "one\n");
        git(source, "add", "README.md");
        git(source, "commit", "-m", "initial");
        git(source, "branch", "-M", "main");
        git(source, "remote", "add", "origin", remote);
        git(source, "push", "-u", "origin", "main");
        git(root, "--git-dir", origin, "symbolic-ref", "HEAD", "refs/heads/main");
        return new RemoteFixture(root, source, remote);
    }

    /** Upstream {@code withRemote}: a fresh temporary root (removed when the test ends) with a remote fixture. */
    static RemoteFixture withRemote() {
        return remoteFixture(Tmp.dir().str());
    }

    static void commit(String source, String content, String message) {
        write(Path.of(source, "README.md").toString(), content);
        git(source, "add", "README.md");
        git(source, "commit", "-m", message);
        git(source, "push");
    }

    static void branch(String source, String name, String content) {
        git(source, "checkout", "-b", name);
        write(Path.of(source, "README.md").toString(), content);
        git(source, "add", "README.md");
        git(source, "commit", "-m", name);
        git(source, "push", "-u", "origin", name);
    }

    /** Upstream {@code indexTree}: the store's own index, written with Git itself. */
    static String indexTree(Git.Repository repository) {
        Map<String, String> env = new HashMap<>(System.getenv());
        env.put("GIT_INDEX_FILE", Path.of(repository.gitDirectory(), "index").toString());
        Exec result = exec(
                null,
                null,
                env,
                "git",
                "--git-dir",
                repository.gitDirectory(),
                "--work-tree",
                repository.worktree(),
                "write-tree");
        return Git.TreeID_make(result.text().strip());
    }

    static List<String> looseObjectIDs(String objects) {
        List<String> out = new ArrayList<>();
        for (String prefix : list(objects)) {
            if (!prefix.matches("^[0-9a-f]{2}$")) continue;
            for (String entry : list(Path.of(objects, prefix).toString())) out.add(prefix + entry);
        }
        return out;
    }

    static List<String> list(String directory) {
        try (var stream = Files.list(Path.of(directory))) {
            return stream.map(p -> p.getFileName().toString()).sorted().toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /** Upstream {@code traced}: built-in git commands named in a GIT_TRACE file. */
    static List<String> traced(String file) {
        List<String> out = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(Path.of(file))) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("trace: built-in: git (\\S+)").matcher(line);
                if (m.find()) out.add(m.group(1));
            }
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return out;
    }

    static Git.CaptureInput captureInput(Git.Repository repository, Git.Repository ignores, Long maximum, String... scopes) {
        return new Git.CaptureInput(repository, Arrays.asList(scopes), ignores, maximum);
    }

    record PackLimits(int looseObjectLimit, int packCountLimit) {}

    /** Upstream {@code countMatches}: all matches of {@code regex} in {@code text}. */
    static List<String> matchesOf(String text, String regex) {
        List<String> out = new ArrayList<>();
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(regex).matcher(text);
        while (matcher.find()) out.add(matcher.group());
        return out;
    }

    @Nested
    @DisplayName("Git")
    class GitSuite {
        @Test
        @DisplayName("discovers repository metadata without a work tree")
        void discoversRepositoryMetadataWithoutAWorkTree() {
            live(() -> {
                Tmp.Dir root = Tmp.dir();
                initRepo(root.str());
                git(root.str(), "config", "core.bare", "true");
                String directory = realpath(root.str());
                Git.Interface git = service();
                Git.Repository repository = Eff.await(git.repo().discover(directory));

                expect(repository.worktree()).toBe(directory);
                expect(repository.gitDirectory()).toBe(Path.of(directory, ".git").toString());
                expect(repository.commonDirectory()).toBe(repository.gitDirectory());
                return null;
            });
        }

        @Test
        @DisplayName("clones a remote and reads checkout metadata")
        void clonesARemoteAndReadsCheckoutMetadata() {
            live(() -> {
                RemoteFixture fixture = withRemote();
                Git.Interface git = service();
                String target = Path.of(fixture.root(), "checkout").toString();
                Git.Repository repository = Eff.await(git.repo().clone(new Git.CloneInput(fixture.remote(), target, null)));

                expect(Eff.await(git.remote().get(repository))).toBe(fixture.remote());
                expect(Eff.await(git.history().head(repository))).toBeString();
                expect(Eff.await(git.history().branch(repository))).toBe("main");
                expect(Eff.await(git.history().defaultRemoteBranch(repository))).toBe("main");
                expect(repository.worktree()).toBe(target);
                expect(repository.gitDirectory()).toBe(Path.of(target, ".git").toString());
                expect(repository.commonDirectory()).toBe(repository.gitDirectory());
                expect(read(Path.of(target, "README.md").toString())).toBe("one\n");
                return null;
            });
        }

        @Test
        @DisplayName("fetches, checks out, and resets remote changes")
        void fetchesChecksOutAndResetsRemoteChanges() {
            live(() -> {
                RemoteFixture fixture = withRemote();
                Git.Interface git = service();
                String target = Path.of(fixture.root(), "checkout").toString();
                Git.Repository repository = Eff.await(git.repo().clone(new Git.CloneInput(fixture.remote(), target, null)));

                commit(fixture.source(), "two\n", "second");
                Eff.await(git.sync().fetchRemotes(repository));
                Eff.await(git.sync().resetHard(repository, "origin/main"));
                expect(read(Path.of(target, "README.md").toString())).toBe("two\n");

                branch(fixture.source(), "feature/docs", "feature\n");
                Eff.await(git.sync().fetchBranch(repository, new Git.RemoteBranch(null, "feature/docs")));
                Eff.await(git.sync().checkoutRemoteBranch(repository, new Git.RemoteBranch(null, "feature/docs")));
                Eff.await(git.sync().resetHard(repository, "origin/feature/docs"));
                expect(Eff.await(git.history().branch(repository))).toBe("feature/docs");
                expect(read(Path.of(target, "README.md").toString())).toBe("feature\n");
                return null;
            });
        }
    }

    @Nested
    @DisplayName("Git worktrees")
    class GitWorktrees {
        @Test
        @DisplayName("creates, lists, and removes linked worktrees")
        void createsListsAndRemovesLinkedWorktrees() {
            live(() -> {
                Tmp.Dir root = Tmp.dir();
                initRepo(root.str());
                String directory = realpath(root.str());
                String worktree = root.str() + "-git-worktree";
                Git.Interface git = service();
                Git.Repository repo = Eff.await(git.repo().discover(directory));
                if (repo == null) throw new IllegalStateException("Repository not found");

                Eff.await(git.worktree().create(repo, worktree, null));

                expect(Eff.await(git.worktree().list(repo)).stream().anyMatch(entry -> entry.directory().endsWith("-git-worktree")))
                        .toBe(true);
                Git.Repository linked = Eff.await(git.repo().discover(worktree));
                expect(linked.worktree()).toBe(realpath(worktree));
                expect(linked.commonDirectory()).toBe(repo.commonDirectory());
                expect(linked.gitDirectory()).not.toBe(repo.gitDirectory());
                Eff.await(git.worktree().remove(linked, worktree, false));
                expect(Eff.await(git.worktree().list(repo)).stream().anyMatch(entry -> entry.directory().endsWith("-git-worktree")))
                        .toBe(false);
                return null;
            });
        }

        @Test
        @DisplayName("reads no remote and no root commits from an unborn repository")
        void readsNoRemoteAndNoRootCommitsFromAnUnbornRepository() {
            live(() -> {
                Tmp.Dir root = Tmp.dir();
                initGit(root.str());
                Git.Interface git = service();
                Git.Repository repo = Eff.await(git.repo().discover(root.str()));
                if (repo == null) throw new IllegalStateException("Repository not found");
                expect(Eff.await(git.remote().get(repo))).toBeUndefined();
                expect(Eff.await(git.history().rootCommits(repo))).toEqual(List.of());
                return null;
            });
        }

        @Test
        @DisplayName("fingerprint changes with repository metadata, including from a linked worktree")
        void fingerprintChangesWithRepositoryMetadataIncludingFromALinkedWorktree() {
            live(() -> {
                Tmp.Dir root = Tmp.dir();
                String main = Path.of(root.str(), "main").toString();
                String linked = Path.of(root.str(), "linked").toString();
                initGit(main);
                Git.Interface git = service();
                java.util.function.Function<String, Effect<String, Object>> fingerprint =
                        dir -> git.repo().fingerprint(Path.of(dir, ".git").toString());

                expect(Eff.await(fingerprint.apply(root.str()))).toBeUndefined();
                String unborn = Eff.await(fingerprint.apply(main));
                expect(unborn).toBeDefined();
                expect(Eff.await(fingerprint.apply(main))).toBe(unborn);

                git(main, "commit", "--allow-empty", "-qm", "root");
                String committed = Eff.await(fingerprint.apply(main));
                expect(committed).not.toBe(unborn);

                git(main, "worktree", "add", "-q", linked);
                String before = Eff.await(fingerprint.apply(linked));
                expect(before).toBeDefined();
                git(main, "remote", "add", "origin", "git@github.com:owner/repo.git");
                expect(Eff.await(fingerprint.apply(main))).not.toBe(committed);
                expect(Eff.await(fingerprint.apply(linked))).not.toBe(before);
                return null;
            });
        }
    }

    @Nested
    @DisplayName("Git trees")
    class GitTrees {
        @Test
        @DisplayName("capture handles check-ignore exit 0")
        void captureHandlesCheckIgnoreExit0() {
            captureHandlesCheckIgnoreExit(0);
        }

        @Test
        @DisplayName("capture handles check-ignore exit 128")
        void captureHandlesCheckIgnoreExit128() {
            captureHandlesCheckIgnoreExit(128);
        }

        private void captureHandlesCheckIgnoreExit(int exitCode) {
            live(() -> {
                Tmp.Dir root = Tmp.dir();
                String project = Path.of(root.str(), "project").toString();
                List<String> paths = List.of("scope/allowed.txt", "scope/ignored name.txt");
                Files.createDirectories(Path.of(project, "scope"));
                initRepo(project);
                for (String file : paths) write(Path.of(project, file).toString(), "one\n");
                git(project, "add", ".");
                git(project, "commit", "-m", "initial");
                Git.Interface git = service();
                Git.Repository source = Eff.await(git.repo().discover(project));
                if (source == null) throw new IllegalStateException("Repository not found");
                Git.Repository repository = Eff.await(git.repo().create(new Git.CreateInput(
                        source.worktree(), Path.of(root.str(), "storage").toString(), source)));
                String before = indexTree(repository);
                for (String file : paths) write(Path.of(project, file).toString(), "two\n");
                write(Path.of(source.gitDirectory(), "info", "exclude").toString(), exitCode == 0 ? paths.get(1) + "\n" : "");
                if (exitCode == 128) write(Path.of(source.gitDirectory(), "config").toString(), "[broken\n");
                byte[] stdin = exitCode == 128 ? new byte[0] : String.join("\0", paths).concat("\0").getBytes(StandardCharsets.UTF_8);
                Exec result = exec(project, stdin, null, "git", "--git-dir", source.gitDirectory(), "--work-tree",
                        source.worktree(), "check-ignore", "--no-index", "--stdin", "-z");
                expect(result.exitCode()).toBe(exitCode);

                Effect<String, Object> capture = git.tree().capture(captureInput(repository, source, null, "scope"));
                if (exitCode == 128) {
                    Object error = T.fail(capture);
                    expect(error).toBeInstanceOf(Git.OperationError.class);
                    expect(((Git.OperationError) error).getMessage()).toContain("bad config line");
                    expect(indexTree(repository)).toBe(before);
                    expect(Eff.await(git.tree().capture(captureInput(repository, source, null, "missing")))).toBe(before);
                    return null;
                }
                String after = Eff.await(capture);
                expect(indexTree(repository)).toBe(after);
                expect(Eff.await(git.index().ignored(source, paths))).toEqual(
                        exitCode == 0 ? Set.of(paths.get(1)) : Set.of());
                expect(Eff.await(git.tree().diff(repository, before, after, null, null, null)).stream()
                                .map(file -> file.status())
                                .toList())
                        .toEqual(List.of("modified", exitCode == 0 ? "deleted" : "modified"));
                return null;
            });
        }

        @Test
        @DisplayName("lists both sides of a rename as separate file changes")
        void listsBothSidesOfARenameAsSeparateFileChanges() {
            live(() -> {
                Tmp.Dir root = Tmp.dir();
                initRepo(root.str());
                git(root.str(), "config", "diff.renames", "true");
                write(Path.of(root.str(), "old name.txt").toString(), "Preserve this content.\n");
                Git.Interface git = service();
                Git.Repository repository = Eff.await(git.repo().discover(root.str()));
                if (repository == null) throw new IllegalStateException("Repository not found");
                String before = Eff.await(git.tree().capture(captureInput(repository, null, null, ".")));
                Files.move(Path.of(root.str(), "old name.txt"), Path.of(root.str(), "new name.txt"));
                String after = Eff.await(git.tree().capture(captureInput(repository, null, null, ".")));

                expect(Eff.await(git.tree().files(repository, before, after))).toEqual(List.of("new name.txt", "old name.txt"));
                expect(Eff.await(git.tree().diff(repository, before, after, null, null, null)).stream()
                                .map(file -> List.of(file.file(), file.status()))
                                .toList())
                        .toEqual(List.of(List.of("new name.txt", "added"), List.of("old name.txt", "deleted")));
                return null;
            });
        }

        @Test
        @DisplayName("caps batched tree patches, keeps per-file stats past the cap, and matches non-ASCII names")
        void capsBatchedTreePatchesKeepsPerFileStatsPastTheCapAndMatchesNonAsciiNames() {
            live(() -> {
                Tmp.Dir root = Tmp.dir();
                initRepo(root.str());
                Git.Interface git = service();
                Git.Repository repository = Eff.await(git.repo().discover(root.str()));
                if (repository == null) throw new IllegalStateException("Repository not found");
                String before = Eff.await(git.tree().capture(captureInput(repository, null, null, ".")));
                long patchLimit = 1024;
                long lines = (long) Math.ceil(patchLimit / 80.0) + 10;
                write(Path.of(root.str(), "a-small.txt").toString(), "small\n");
                write(Path.of(root.str(), "b-large.txt").toString(), "x".repeat(79).concat("\n").repeat((int) lines));
                Files.write(Path.of(root.str(), "c-binary.bin"), new byte[] {0, 1, 2, 3});
                write(Path.of(root.str(), "a-café.txt").toString(), "café\n");
                String after = Eff.await(git.tree().capture(captureInput(repository, null, null, ".")));

                List<FileDiffView> diffs = Eff.await(git.tree().diff(repository, before, after, 0, null, patchLimit))
                        .stream()
                        .map(FileDiffView::of)
                        .toList();
                expect(diffs.stream().map(item -> List.of(item.file(), item.status(), item.additions(), item.deletions())).toList())
                        .toEqual(List.of(
                                List.of("a-café.txt", "added", 1L, 0L),
                                List.of("a-small.txt", "added", 1L, 0L),
                                List.of("b-large.txt", "added", lines, 0L),
                                List.of("c-binary.bin", "added", 0L, 0L)));
                // Patch headers are not NUL-delimited; a quoted (octal-escaped) header would orphan this chunk.
                expect(diffs.get(0).patch()).toContain("+café\n");
                expect(diffs.get(1).patch()).toContain("+small\n");
                expect(diffs.get(2).patch()).toBe(Patch.emptyPatch("b-large.txt"));
                expect(diffs.get(3).patch()).toBe("");
                expect(Eff.await(git.tree().diff(repository, before, after, null, List.of(), null))).toEqual(List.of());
                return null;
            });
        }

        @Test
        @DisplayName("diffs a path selection longer than any platform command line")
        void diffsAPathSelectionLongerThanAnyPlatformCommandLine() {
            live(() -> {
                Tmp.Dir root = Tmp.dir();
                initRepo(root.str());
                Files.createDirectories(Path.of(root.str(), "dir", "nested"));
                write(Path.of(root.str(), "changed.txt").toString(), "before\n");
                write(Path.of(root.str(), "removed.txt").toString(), "removed\n");
                write(Path.of(root.str(), "dir", "nested", "file.txt").toString(), "before\n");
                Git.Interface git = service();
                Git.Repository repository = Eff.await(git.repo().discover(root.str()));
                if (repository == null) throw new IllegalStateException("Repository not found");
                String before = Eff.await(git.tree().capture(captureInput(repository, null, null, ".")));
                write(Path.of(root.str(), "changed.txt").toString(), "after\n");
                Files.delete(Path.of(root.str(), "removed.txt"));
                write(Path.of(root.str(), "dir", "nested", "file.txt").toString(), "after\n");
                write(Path.of(root.str(), "first.txt").toString(), "first\n");
                write(Path.of(root.str(), "last.txt").toString(), "last\n");
                write(Path.of(root.str(), "unselected.txt").toString(), "unselected\n");
                String after = Eff.await(git.tree().capture(captureInput(repository, null, null, ".")));
                boolean windows = System.getProperty("os.name", "").toLowerCase().startsWith("windows");
                List<String> paths = new ArrayList<>(List.of("first.txt", "changed.txt", "removed.txt", "dir"));
                for (int index = 0; index < (windows ? 600 : 25_000); index++) {
                    paths.add(String.format("missing/%06d/%s.txt", index, "x".repeat(80)));
                }
                paths.add("last.txt");

                List<FileDiffView> diffs = Eff.await(git.tree().diff(repository, before, after, null, paths, null))
                        .stream()
                        .map(FileDiffView::of)
                        .toList();
                expect(diffs.stream().map(item -> List.of(item.file(), item.status(), item.additions(), item.deletions())).toList())
                        .toEqual(List.of(
                                List.of("changed.txt", "modified", 1L, 1L),
                                List.of("dir/nested/file.txt", "modified", 1L, 1L),
                                List.of("first.txt", "added", 1L, 0L),
                                List.of("last.txt", "added", 1L, 0L),
                                List.of("removed.txt", "deleted", 0L, 1L)));
                expect(diffs.get(0).patch()).toContain("-before\n+after\n");
                expect(diffs.get(2).patch()).toContain("+first\n");
                expect(diffs.get(4).patch()).toContain("-removed\n");
                expect(indexTree(repository)).toBe(after);
                return null;
            });
        }

        @Test
        @DisplayName("captures, compares, previews, and restores scoped trees")
        void capturesComparesPreviewsAndRestoresScopedTrees() {
            live(() -> {
                Tmp.Dir root = Tmp.dir();
                initRepo(root.str());
                Files.createDirectories(Path.of(root.str(), "scope"));
                write(Path.of(root.str(), "scope", "tracked.txt").toString(), "one\n");
                write(Path.of(root.str(), "outside.txt").toString(), "outside\n");
                git(root.str(), "add", ".");
                git(root.str(), "commit", "-m", "initial");
                Git.Interface git = service();
                Git.Repository source = Eff.await(git.repo().discover(root.str()));
                if (source == null) throw new IllegalStateException("Repository not found");
                String storage = Path.of(root.str(), ".snapshot storage").toString();
                Git.Repository repository = Eff.await(git.repo().create(new Git.CreateInput(source.worktree(), storage, source)));
                git(null, "--git-dir", storage, "config", "--add", "include.path", "first.gitconfig");
                git(null, "--git-dir", storage, "config", "--add", "include.path", "second.gitconfig");
                git(null, "--git-dir", storage, "config", "core.autocrlf", "true");
                Eff.await(git.repo().create(new Git.CreateInput(source.worktree(), storage, source)));
                expect(git(null, "--git-dir", storage, "config", "--local", "--includes", "core.autocrlf")).toBe("false\n");
                expect(matchesOf(read(Path.of(storage, "config").toString()), "opencode\\.gitconfig")).toHaveLength(1);
                expect(git(null, "--git-dir", storage, "config", "--local", "--get-all", "include.path"))
                        .toBe("opencode.gitconfig\nfirst.gitconfig\nsecond.gitconfig\n");
                String before = Eff.await(git.tree().capture(captureInput(repository, null, null, "scope")));

                write(Path.of(root.str(), "scope", "tracked.txt").toString(), "two\n");
                write(Path.of(root.str(), "scope", "added.txt").toString(), "added\n");
                write(Path.of(root.str(), "outside.txt").toString(), "changed outside\n");
                String after = Eff.await(git.tree().capture(captureInput(repository, null, null, "scope")));

                expect(Eff.await(git.tree().files(repository, before, after))).toEqual(List.of("scope/added.txt", "scope/tracked.txt"));
                expect(Eff.await(git.tree().diff(repository, before, after, 1, null, null)).stream()
                                .map(item -> List.of(item.file(), item.status()))
                                .toList())
                        .toEqual(List.of(List.of("scope/added.txt", "added"), List.of("scope/tracked.txt", "modified")));

                Eff.await(git.tree().restore(repository, Map.of("scope/tracked.txt", before)));
                expect(read(Path.of(root.str(), "scope", "tracked.txt").toString())).toBe("one\n");
                expect(read(Path.of(root.str(), "scope", "added.txt").toString())).toBe("added\n");
                expect(read(Path.of(root.str(), "outside.txt").toString())).toBe("changed outside\n");
                return null;
            });
        }

    }

    /** A {@link opencode.schema.FileDiff.Info} with its numeric fields read as longs, for list comparisons. */
    record FileDiffView(String file, String status, Object additions, Object deletions, String patch) {
        static FileDiffView of(opencode.schema.FileDiff.Info info) {
            return new FileDiffView(info.file(), info.status(), info.additions(), info.deletions(), info.patch());
        }
    }

    @Nested
    @DisplayName("Git objects")
    class GitObjects {
        @Test
        @DisplayName("packs loose objects and combines packs without losing or delegating any object")
        void packsLooseObjectsAndCombinesPacksWithoutLosingOrDelegatingAnyObject() {
            live(() -> {
                Tmp.Dir root = Tmp.dir();
                String project = Path.of(root.str(), "project").toString();
                Files.createDirectories(Path.of(project));
                initRepo(project);
                write(Path.of(project, "seed.txt").toString(), "seed\n");
                sh(project, "sh", "-c", "git add . && git commit -q -m initial");
                Git.Interface git = service();
                Git.Repository source = Eff.await(git.repo().discover(project));
                if (source == null) throw new IllegalStateException("Repository not found");
                Git.Repository repository = Eff.await(git.repo().create(new Git.CreateInput(
                        source.worktree(), Path.of(root.str(), "storage").toString(), source)));
                java.util.function.Supplier<String> capture = () ->
                        Eff.await(git.tree().capture(captureInput(repository, source, null, ".")));
                List<String> trees = new ArrayList<>();
                trees.add(capture.get());
                int looseFiles = 24;
                int packBatches = 2;
                PackLimits limits = new PackLimits(20, 3);
                // Below default thresholds, pack returns without work.
                Eff.await(git.objects().pack(repository, null, null));
                // Enough distinct content to cross the loose-object threshold.
                for (int index = 0; index < looseFiles; index++) {
                    write(Path.of(project, "gen", "d" + (index % 4), "f" + index + ".txt").toString(), index + "\n");
                }
                trees.add(capture.get());
                String objects = Path.of(repository.gitDirectory(), "objects").toString();
                String alternates = Path.of(objects, "info", "alternates").toString();
                // Objects stored in the snapshot repository itself, excluding anything borrowed through alternates.
                java.util.function.Supplier<List<String>> everything = () -> {
                    String borrowed = read(alternates);
                    try {
                        Files.delete(Path.of(alternates));
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                    String listed = git(null, "--git-dir", repository.gitDirectory(), "cat-file", "--batch-all-objects", "--batch-check=%(objectname)");
                    write(alternates, borrowed);
                    return Arrays.stream(listed.split("\n")).filter(s -> !s.isEmpty()).sorted().toList();
                };
                List<String> before = everything.get();
                expect(looseObjectIDs(objects).size()).toBeGreaterThan(limits.looseObjectLimit());

                Eff.await(git.objects().pack(repository, limits.looseObjectLimit(), limits.packCountLimit()));
                expect(looseObjectIDs(objects)).toEqual(List.of());
                expect(everything.get()).toEqual(before);

                for (int batch = 0; batch < packBatches; batch++) {
                    write(Path.of(project, "batch-" + batch + ".txt").toString(), batch + "\n");
                    trees.add(capture.get());
                    List<String> list = looseObjectIDs(objects);
                    byte[] stdin = (String.join("\n", list) + "\n").getBytes(StandardCharsets.UTF_8);
                    exec(null, stdin, null, "git", "--git-dir", repository.gitDirectory(), "pack-objects", "-q",
                            Path.of(objects, "pack", "pack").toString());
                    git(null, "--git-dir", repository.gitDirectory(), "prune-packed");
                }
                java.util.function.Supplier<List<String>> packs = () -> list(Path.of(objects, "pack").toString()).stream()
                        .filter(file -> file.endsWith(".pack"))
                        .toList();
                expect(packs.get().size()).toBeGreaterThanOrEqual(limits.packCountLimit());
                List<String> merged = everything.get();

                Eff.await(git.objects().pack(repository, limits.looseObjectLimit(), limits.packCountLimit()));
                expect(packs.get().size()).toBe(1);
                expect(everything.get()).toEqual(merged);

                expect(Eff.await(git.tree().files(repository, trees.get(0), trees.get(trees.size() - 1))).size())
                        .toBe(looseFiles + packBatches);
                return null;
            });
        }
    }

    @Nested
    @DisplayName("Git capture")
    class GitCapture {
        @Test
        @DisplayName("applies both the store's own and the source's ignore rules and never splits the index")
        void appliesBothTheStoresOwnAndTheSourcesIgnoreRulesAndNeverSplitsTheIndex() {
            live(() -> {
                Tmp.Dir root = Tmp.dir();
                String project = Path.of(root.str(), "project").toString();
                Files.createDirectories(Path.of(project));
                initRepo(project);
                write(Path.of(project, "tracked.bin").toString(), "small\n");
                sh(project, "sh", "-c", "git add . && git commit -q -m initial");
                write(Path.of(project, ".git", "info", "exclude").toString(), "source-ignored/\n");
                Git.Interface git = service();
                Git.Repository source = Eff.await(git.repo().discover(project));
                if (source == null) throw new IllegalStateException("Repository not found");
                String storage = Path.of(root.str(), "storage").toString();
                Git.Repository repository = Eff.await(git.repo().create(new Git.CreateInput(source.worktree(), storage, source)));
                // Rules an init template left in the store keep applying, and a split index would lose entries.
                write(Path.of(storage, "info", "exclude").toString(), "store-ignored/\n");
                git(null, "--git-dir", storage, "config", "core.splitIndex", "true");
                java.util.function.Supplier<String> capture = () ->
                        Eff.await(git.tree().capture(captureInput(repository, source, null, ".")));
                String before = capture.get();
                write(Path.of(project, "tracked.bin").toString(), "changed\n");
                write(Path.of(project, "store-ignored", "a.txt").toString(), "a\n");
                write(Path.of(project, "source-ignored", "b.txt").toString(), "b\n");
                write(Path.of(project, "kept.txt").toString(), "kept\n");
                String after = capture.get();
                expect(Eff.await(git.tree().files(repository, before, after))).toEqual(List.of("kept.txt", "tracked.bin"));
                expect(capture.get()).toBe(after);
                expect(read(Path.of(storage, "info", "exclude").toString())).toStartWith("store-ignored/\n");
                return null;
            });
        }

        @Test
        @DisplayName("queued captures share one capture that still sees changes made before the call")
        void queuedCapturesShareOneCaptureThatStillSeesChangesMadeBeforeTheCall() {
            live(() -> {
                CaptureSetup setup = captureSetup();
                String before = setup.capture().apply(null);
                write(Path.of(setup.project(), "a.txt").toString(), "changed\n");
                String trace = Path.of(setup.root().str(), "trace").toString();
                // Upstream Effect.all(Array.from({ length: 4 }, capture), { concurrency: "unbounded" })
                List<String> trees = withEnv(Map.of("GIT_TRACE", trace), () -> Eff.await(
                        Effect.forEach(
                                List.of(0, 1, 2, 3),
                                (Integer index) -> Effect.<String, Object>fnUntraced(() -> setup.capture().apply(null)),
                                Effect.ForEachOptions.unbounded())));
                expect(new java.util.HashSet<>(trees).size()).toBe(1);
                expect(Eff.await(setup.service().tree().files(setup.repository(), before, trees.get(0))))
                        .toEqual(List.of("a.txt"));
                expect(traced(trace).stream().filter(command -> command.equals("ls-files")).count()).toBeLessThanOrEqual(2L);
                return null;
            });
        }

        @Test
        @DisplayName("skips repeat ignore checks for oversized and info/exclude-only untracked files")
        void skipsRepeatIgnoreChecksForOversizedAndInfoExcludeOnlyUntrackedFiles() {
            live(() -> {
                CaptureSetup setup = captureSetup();
                write(Path.of(setup.project(), ".git", "info", "exclude").toString(), "excluded.txt\n");
                write(Path.of(setup.project(), "excluded.txt").toString(), "x\n");
                write(Path.of(setup.project(), "large.txt").toString(), "too large\n");
                String first = setup.capture().apply(4L);
                String trace = Path.of(setup.root().str(), "trace").toString();
                expect(withEnv(Map.of("GIT_TRACE", trace), () -> setup.capture().apply(4L))).toBe(first);
                expect(traced(trace).stream().sorted().toList()).toEqual(List.of("diff-files", "ls-files"));
                String entries = git(null, "--git-dir", Path.of(setup.root().str(), "storage").toString(), "ls-tree", "--name-only", first);
                expect(Arrays.stream(entries.split("\n")).filter(s -> !s.isEmpty()).toList()).toEqual(List.of("a.txt", "b.txt"));
                return null;
            });
        }

        @Test
        @DisplayName("seeds and rebuilds the store from a source with a split index")
        void seedsAndRebuildsTheStoreFromASourceWithASplitIndex() {
            live(() -> {
                Tmp.Dir root = Tmp.dir();
                String project = Path.of(root.str(), "project").toString();
                Files.createDirectories(Path.of(project));
                initRepo(project);
                write(Path.of(project, "a.txt").toString(), "one\n");
                sh(project, "sh", "-c", "git add . && git commit -q -m initial && git update-index --split-index");
                Git.Interface git = service();
                Git.Repository source = Eff.await(git.repo().discover(project));
                if (source == null) throw new IllegalStateException("Repository not found");
                String storage = Path.of(root.str(), "storage").toString();
                Git.Repository repository = Eff.await(git.repo().create(new Git.CreateInput(source.worktree(), storage, source)));
                java.util.function.Supplier<String> capture = () ->
                        Eff.await(git.tree().capture(captureInput(repository, source, null, ".")));
                String before = capture.get();
                write(Path.of(project, "a.txt").toString(), "two\n");
                String after = capture.get();
                expect(Eff.await(git.tree().files(repository, before, after))).toEqual(List.of("a.txt"));
                Eff.await(git.tree().restore(repository, Map.of("a.txt", before)));
                expect(read(Path.of(project, "a.txt").toString())).toBe("one\n");

                write(Path.of(storage, "index").toString(), "not an index");
                expect(capture.get()).toBe(before);
                expect(list(storage).stream().filter(entry -> entry.startsWith("sharedindex.")).toList()).toEqual(List.of());
                return null;
            });
        }
    }

    record CaptureSetup(Tmp.Dir root, String project, Git.Repository repository, Git.Interface service,
            Function<Long, String> capture) {}

    /** Upstream {@code captureSetup}: a project with two committed files, and a storage repository seeded from it. */
    static CaptureSetup captureSetup() {
        Tmp.Dir root = Tmp.dir();
        String project = Path.of(root.str(), "project").toString();
        try {
            Files.createDirectories(Path.of(project));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        initRepo(project);
        write(Path.of(project, "a.txt").toString(), "a\n");
        write(Path.of(project, "b.txt").toString(), "b\n");
        git(project, "add", ".");
        git(project, "commit", "-q", "-m", "initial");
        Git.Interface service = service();
        Git.Repository source = Eff.await(service.repo().discover(project));
        if (source == null) throw new IllegalStateException("Repository not found");
        Git.Repository repository = Eff.await(service.repo().create(new Git.CreateInput(
                source.worktree(), Path.of(root.str(), "storage").toString(), source)));
        Function<Long, String> capture = maximum ->
                Eff.await(service.tree().capture(captureInput(repository, source, maximum, ".")));
        return new CaptureSetup(root, project, repository, service, capture);
    }

    /**
     * Upstream {@code withEnv}: sets the variables on the process environment (as seen by spawned children), runs the
     * body, and restores the previous values.
     */
    static <A> A withEnv(Map<String, String> variables, java.util.function.Supplier<A> body) {
        Map<String, String> previous = new java.util.HashMap<>();
        for (String key : variables.keySet()) previous.put(key, AppProcess.getProcessEnv(key));
        variables.forEach(AppProcess::setProcessEnv);
        try {
            return body.get();
        } finally {
            previous.forEach(AppProcess::setProcessEnv);
        }
    }

    @Nested
    @DisplayName("Git capture recovery")
    class GitCaptureRecovery {
        record Setup(Tmp.Dir root, String project, Git.Repository repository, java.util.function.Supplier<String> capture) {}

        Setup setup() {
            Tmp.Dir root = Tmp.dir();
            String project = Path.of(root.str(), "project").toString();
            try {
                Files.createDirectories(Path.of(project));
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            initRepo(project);
            write(Path.of(project, "a.txt").toString(), "a\n");
            write(Path.of(project, "b.txt").toString(), "b\n");
            git(project, "add", ".");
            git(project, "commit", "-q", "-m", "initial");
            Git.Interface git = service();
            Git.Repository source = Eff.await(git.repo().discover(project));
            if (source == null) throw new IllegalStateException("Repository not found");
            Git.Repository repository = Eff.await(git.repo().create(new Git.CreateInput(
                    source.worktree(), Path.of(root.str(), "storage").toString(), source)));
            java.util.function.Supplier<String> capture = () ->
                    Eff.await(git.tree().capture(captureInput(repository, source, null, ".")));
            return new Setup(root, project, repository, capture);
        }

        @Test
        @DisplayName("sweeps abandoned temporary indexes by their creation time, not their mtime")
        void sweepsAbandonedTemporaryIndexesByTheirCreationTimeNotTheirMtime() {
            live(() -> {
                Setup s = setup();
                long twoHoursAgo = System.currentTimeMillis() - 2L * 60 * 60 * 1000;
                String live = Path.of(s.repository().gitDirectory(), "index.opencode-" + System.currentTimeMillis() + "-1-live").toString();
                String abandoned = Path.of(s.repository().gitDirectory(), "index.opencode-" + twoHoursAgo + "-1-abandoned").toString();
                write(live, "");
                write(abandoned, "");
                // A hard link to an index nobody wrote for hours carries that old mtime while in use.
                Files.setLastModifiedTime(Path.of(live), java.nio.file.attribute.FileTime.fromMillis(twoHoursAgo));
                s.capture().get();
                expect(Files.exists(Path.of(live))).toBe(true);
                expect(Files.exists(Path.of(abandoned))).toBe(false);
                return null;
            });
        }

        @Test
        @DisplayName("records a tracked file replaced by an embedded repository as a gitlink")
        void recordsATrackedFileReplacedByAnEmbeddedRepositoryAsAGitlink() {
            live(() -> {
                Setup s = setup();
                s.capture().get();
                Path a = Path.of(s.project(), "a.txt");
                Files.delete(a);
                write(Path.of(s.project(), "a.txt", "inner.txt").toString(), "inner\n");
                initRepo(Path.of(s.project(), "a.txt").toString());
                git(Path.of(s.project(), "a.txt").toString(), "add", ".");
                git(Path.of(s.project(), "a.txt").toString(), "commit", "-q", "-m", "inner");
                String tree = s.capture().get();
                String entry = git(null, "--git-dir", s.repository().gitDirectory(), "ls-tree", tree, "a.txt");
                expect(entry).toStartWith("160000 commit ");
                return null;
            });
        }

        @Test
        @DisplayName("keeps the index when Git cannot even start")
        void keepsTheIndexWhenGitCannotEvenStart() {
            live(() -> {
                Setup s = setup();
                String before = s.capture().get();
                String moved = Path.of(s.root().str(), "moved").toString();
                Files.move(Path.of(s.project()), Path.of(moved));
                expect(Exit.isFailure(T.exit(service().tree().capture(captureInput(s.repository(), null, null, "."))))).toBe(true);
                Files.move(Path.of(moved), Path.of(s.project()));
                expect(Files.exists(Path.of(s.repository().gitDirectory(), "index"))).toBe(true);
                expect(s.capture().get()).toBe(before);
                return null;
            });
        }
    }
}
