package opencode.core;

import effect4j.Context;
import effect4j.Deferred;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.Fiber;
import effect4j.Layer;
import effect4j.Schema;
import effect4j.Tagged;
import effect4j.UninterruptibleMask;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import opencode.core.effect.KeyedMutex;
import opencode.core.util.GitExecutable;
import opencode.core.vcs.Patch;
import opencode.schema.FileDiff;
import opencode.util.AppProcess;
import opencode.util.FsUtil;

/**
 * Port of core/src/git.ts (namespace {@code Git}).
 *
 * <p>Mapping notes:
 * <ul>
 *   <li>{@code AbsolutePath}, {@code RelativePath} and the branded {@code TreeID} are plain {@code String}s;
 *       {@link #TreeID_make} stands for {@code TreeID.make}.</li>
 *   <li>The service groups ({@code repo}, {@code remote}, ...) are the nested {@code *Api} interfaces of
 *       {@link Interface}. Each error channel is {@code Object}; failures are {@link OperationError},
 *       {@link CommandError} or {@link WorktreeError} (all {@link Tagged}), or a defect.</li>
 *   <li>{@code Effect.gen} bodies are direct style: {@code yield* x} is {@code Eff.await(x)}.</li>
 *   <li>Depends on {@code FsUtil} (util/src/fs-util.ts), {@code AppProcess} (util/src/process.ts) and
 *       {@code GitExecutable} (core/src/util/git-executable.ts); see the status file for their assumed shapes.</li>
 * </ul>
 */
public final class Git {
    private Git() {}

    /** Upstream {@code Schema.String.pipe(Schema.brand("Git.TreeID"))}. */
    public static final Schema<String> TreeID = Schema.string().branded("Git.TreeID");

    /** Upstream {@code TreeID.make}. */
    public static String TreeID_make(String value) {
        return value;
    }

    // Included from $GIT_DIR/config via include.path (git >= 1.7.10); OpenCode owns
    // this file entirely, so updates are plain rewrites with no config parsing.
    static final String snapshotConfigFile = "opencode.gitconfig";
    static final String snapshotConfigInclude = "[include]\n\tpath = " + snapshotConfigFile + "\n";
    static final String snapshotConfig = "[core]\n"
            + "\tautocrlf = false\n"
            + "\tlongpaths = true\n"
            + "\tsymlinks = true\n"
            + "\tfsmonitor = false\n"
            + "\tuntrackedCache = true\n"
            + "\t# A split index cannot name its shared file once manyFiles skips index checksums.\n"
            + "\tsplitIndex = false\n"
            + "[feature]\n"
            + "\tmanyFiles = true\n"
            + "[index]\n"
            + "\tversion = 4\n"
            + "\tthreads = true\n";

    static final String temporaryIndexPrefix = "index.opencode-";
    // Like `git gc --auto`, pack once loose objects accumulate, and combine packs before lookups slow down.
    // Room for paths on one Git command line after the Git path, repository flags, and quoting. Windows caps a command
    // line at 32,767 characters. macOS caps arguments plus environment at 1 MiB, and Linux caps them at 2 MiB by default.
    static final long argumentBudget = isWindows() ? 24_000L : 128L * 1024L;
    static final int looseObjectLimit = 2048;
    static final int packCountLimit = 16;

    /** Upstream {@code Git.Repository} (Schema.Class). */
    public record Repository(String worktree, String gitDirectory, String commonDirectory) {}

    /** Upstream {@code CaptureInput}; nullable fields are optional in TypeScript. */
    public record CaptureInput(
            Repository repository,
            List<String> scopes,
            Repository ignores,
            Long maximumUntrackedFileBytes) {}

    /** Upstream {@code Git.OperationError} (TaggedError). */
    public static final class OperationError extends RuntimeException implements Tagged {
        public static final String TAG = "Git.OperationError";
        private final String operation;
        private final String directory;
        private final Object cause;

        public OperationError(String operation, String directory, String message, Object cause) {
            super(message);
            this.operation = operation;
            this.directory = directory;
            this.cause = cause;
        }

        public String operation() {
            return operation;
        }

        public String directory() {
            return directory;
        }

        public Object cause() {
            return cause;
        }

        @Override
        public String _tag() {
            return TAG;
        }
    }

    /** Git could not answer: the spawn failed or it exited with an unexpected status. */
    public static final class CommandError extends RuntimeException implements Tagged {
        public static final String TAG = "Git.CommandError";
        private final List<String> args;
        private final Integer exitCode;
        private final Object cause;

        public CommandError(List<String> args, Integer exitCode, Object cause) {
            super("Git command failed: git " + String.join(" ", args) + (exitCode == null ? "" : " (exit " + exitCode + ")"));
            this.args = List.copyOf(args);
            this.exitCode = exitCode;
            this.cause = cause;
        }

        public List<String> args() {
            return args;
        }

        public Integer exitCode() {
            return exitCode;
        }

        public Object cause() {
            return cause;
        }

        @Override
        public String _tag() {
            return TAG;
        }
    }

    /** Upstream {@code Git.Worktree} (Schema.Class). */
    public record Worktree(String directory, String kind) {}

    /** Upstream {@code Git.WorktreeError} (TaggedError). */
    public static final class WorktreeError extends RuntimeException implements Tagged {
        public static final String TAG = "Git.WorktreeError";
        private final String operation;
        private final String directory;
        private final Boolean forceRequired;
        private final Object cause;

        public WorktreeError(String operation, String directory, String message, Boolean forceRequired, Object cause) {
            super(message);
            this.operation = operation;
            this.directory = directory;
            this.forceRequired = forceRequired;
            this.cause = cause;
        }

        public String operation() {
            return operation;
        }

        public String directory() {
            return directory;
        }

        public Boolean forceRequired() {
            return forceRequired;
        }

        public Object cause() {
            return cause;
        }

        @Override
        public String _tag() {
            return TAG;
        }
    }

    public record CloneInput(String remote, String directory, String branch) {}

    public record CreateInput(String worktree, String gitDirectory, Repository seed) {}

    /** {@code { remote?: string; branch: string }}; {@code remote} null means origin. */
    public record RemoteBranch(String remote, String branch) {}

    public interface RepoApi {
        /** Null when {@code input} is not inside a repository. */
        Effect<Repository, Object> discover(String input);

        /** Null when {@code dotGit} is not a readable repository. */
        Effect<String, Object> fingerprint(String dotGit);

        Effect<Repository, Object> clone(CloneInput input);

        Effect<Repository, Object> create(CreateInput input);
    }

    public interface RemoteApi {
        /** Null when the remote doesn't exist. */
        Effect<String, Object> get(Repository repository);

        Effect<String, Object> get(Repository repository, String name);
    }

    public interface HistoryApi {
        Effect<String, Object> head(Repository repository);

        Effect<String, Object> branch(Repository repository);

        Effect<String, Object> defaultRemoteBranch(Repository repository);

        Effect<String, Object> defaultRemoteBranch(Repository repository, String remote);

        /** Empty when HEAD is unborn. */
        Effect<List<String>, Object> rootCommits(Repository repository);
    }

    public interface SyncApi {
        Effect<Void, Object> fetchRemotes(Repository repository);

        Effect<Void, Object> fetchBranch(Repository repository, RemoteBranch input);

        Effect<Void, Object> checkoutRemoteBranch(Repository repository, RemoteBranch input);

        Effect<Void, Object> resetHard(Repository repository, String revision);
    }

    public interface WorktreeApi {
        Effect<Repository, Object> create(Repository repository, String directory, String ref);

        Effect<Void, Object> remove(Repository repository, String directory, boolean force);

        Effect<List<Worktree>, Object> list(Repository repository);
    }

    public interface IndexApi {
        Effect<Set<String>, Object> ignored(Repository repository, List<String> paths);
    }

    public interface TreeApi {
        Effect<String, Object> capture(CaptureInput input);

        Effect<List<String>, Object> files(Repository repository, String from, String to);

        Effect<List<FileDiff.Info>, Object> diff(
                Repository repository,
                String from,
                String to,
                Integer context,
                List<String> paths,
                Long maxTotalPatchBytes);

        /** {@code files} maps each path to the tree whose content it is restored to. */
        Effect<Void, Object> restore(Repository repository, Map<String, String> files);
    }

    public interface ObjectsApi {
        /** Pack loose objects and combine small packs without dropping any object; null limits use the defaults. */
        Effect<Void, Object> pack(Repository repository, Integer looseObjectLimit, Integer packCountLimit);
    }

    /** Upstream {@code Git.Interface}. */
    public record Interface(
            RepoApi repo,
            RemoteApi remote,
            HistoryApi history,
            SyncApi sync,
            WorktreeApi worktree,
            IndexApi index,
            TreeApi tree,
            ObjectsApi objects) {}

    /** Upstream {@code Git.Service}. */
    public static final Context.Key<Interface> Service = new Context.Key<>("@opencode/Git", Interface.class);

    /** Upstream {@code Git.node}: the layer that builds the service from FSUtil and AppProcess. */
    public static Layer<Interface> layer() {
        return Layer.effect(Service, Eff.gen(() -> {
            FsUtil.Interface fs = Eff.await(Effect.service(FsUtil.Service));
            AppProcess.Interface proc = Eff.await(Effect.service(AppProcess.Service));
            return new Live(fs, proc).service();
        }));
    }

    // ------------------------------------------------------------------ results and options

    private record Result(int exitCode, String text, String stderr, boolean truncated) {}

    private record RepositoryOptions(Object stdin, Map<String, String> env, Long maxOutputBytes, String index) {}

    private record Changes(List<String> tracked, List<String> untracked) {}

    private record Last(String fingerprint, String tree) {}

    private record Combined(String pack, List<String> oids) {}

    private record Loose(String oid, String file) {}

    private record Installed<A>(A value, String installed) {}

    private record Plan(String tree, List<String> present, List<String> absent) {}

    private record Groups(List<FileDiff.Info> diffs, long patchBytes, boolean truncated) {}

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().startsWith("windows");
    }

    /** Upstream {@code Git.Interface} implementation: one instance per layer build, closing over FSUtil and AppProcess. */
    private static final class Live {
        private final FsUtil.Interface fs;
        private final AppProcess.Interface proc;
        private final KeyedMutex.Mutex<String> locks = KeyedMutex.makeUnsafe();
        // A clean capture returns the tree last written from the exact index it scanned.
        private final Map<String, Last> lastCaptures = new ConcurrentHashMap<>();
        private final Set<String> preparedStores = ConcurrentHashMap.newKeySet();
        private final Map<String, Deferred<String, Object>> pendingCaptures = new ConcurrentHashMap<>();
        // Untracked files skipped for size, by path, with the stamp they had when skipped.
        private final Map<String, Map<String, String>> oversizedFiles = new ConcurrentHashMap<>();

        Live(FsUtil.Interface fs, AppProcess.Interface proc) {
            this.fs = fs;
            this.proc = proc;
        }

        Interface service() {
            return new Interface(
                    new RepoApi() {
                        public Effect<Repository, Object> discover(String input) {
                            return Live.this.discover(input);
                        }

                        public Effect<String, Object> fingerprint(String dotGit) {
                            return Live.this.fingerprint(dotGit);
                        }

                        public Effect<Repository, Object> clone(CloneInput input) {
                            return Live.this.clone(input);
                        }

                        public Effect<Repository, Object> create(CreateInput input) {
                            return Live.this.create(input);
                        }
                    },
                    new RemoteApi() {
                        public Effect<String, Object> get(Repository repository) {
                            return Live.this.remote(repository, "origin");
                        }

                        public Effect<String, Object> get(Repository repository, String name) {
                            return Live.this.remote(repository, name);
                        }
                    },
                    new HistoryApi() {
                        public Effect<String, Object> head(Repository repository) {
                            return Live.this.head(repository);
                        }

                        public Effect<String, Object> branch(Repository repository) {
                            return Live.this.branch(repository);
                        }

                        public Effect<String, Object> defaultRemoteBranch(Repository repository) {
                            return Live.this.remoteHead(repository, "origin");
                        }

                        public Effect<String, Object> defaultRemoteBranch(Repository repository, String remote) {
                            return Live.this.remoteHead(repository, remote);
                        }

                        public Effect<List<String>, Object> rootCommits(Repository repository) {
                            return Live.this.roots(repository);
                        }
                    },
                    new SyncApi() {
                        public Effect<Void, Object> fetchRemotes(Repository repository) {
                            return Live.this.fetch(repository);
                        }

                        public Effect<Void, Object> fetchBranch(Repository repository, RemoteBranch input) {
                            return Live.this.fetchBranch(repository, input);
                        }

                        public Effect<Void, Object> checkoutRemoteBranch(Repository repository, RemoteBranch input) {
                            return Live.this.checkout(repository, input);
                        }

                        public Effect<Void, Object> resetHard(Repository repository, String revision) {
                            return Live.this.reset(repository, revision);
                        }
                    },
                    new WorktreeApi() {
                        public Effect<Repository, Object> create(Repository repository, String directory, String ref) {
                            return Live.this.worktreeCreate(repository, directory, ref);
                        }

                        public Effect<Void, Object> remove(Repository repository, String directory, boolean force) {
                            return Live.this.worktreeRemove(repository, directory, force);
                        }

                        public Effect<List<Worktree>, Object> list(Repository repository) {
                            return Live.this.worktreeList(repository);
                        }
                    },
                    new IndexApi() {
                        public Effect<Set<String>, Object> ignored(Repository repository, List<String> paths) {
                            return Live.this.ignored(repository, paths);
                        }
                    },
                    new TreeApi() {
                        public Effect<String, Object> capture(CaptureInput input) {
                            return Live.this.captureTree(input);
                        }

                        public Effect<List<String>, Object> files(Repository repository, String from, String to) {
                            return Live.this.treeFiles(repository, from, to);
                        }

                        public Effect<List<FileDiff.Info>, Object> diff(
                                Repository repository,
                                String from,
                                String to,
                                Integer context,
                                List<String> paths,
                                Long maxTotalPatchBytes) {
                            return Live.this.treeDiff(repository, from, to, context, paths, maxTotalPatchBytes);
                        }

                        public Effect<Void, Object> restore(Repository repository, Map<String, String> files) {
                            return Live.this.restore(repository, files);
                        }
                    },
                    new ObjectsApi() {
                        public Effect<Void, Object> pack(Repository repository, Integer looseLimit, Integer packLimit) {
                            return Live.this.packObjects(repository, looseLimit, packLimit);
                        }
                    });
        }

        // -------------------------------------------------------------- repository discovery

        private Effect<Repository, Object> discover(String input) {
            return Eff.gen(() -> {
                String dotgit = Eff.await(fs.up(List.of(".git"), input, "first")
                        .map(matches -> matches.isEmpty() ? null : matches.get(0))
                        .orElseSucceed(null));
                if (dotgit == null) return null;

                String cwd = dirname(dotgit);
                Result result = Eff.await(run(cwd, List.of("rev-parse", "--git-dir", "--git-common-dir", "--show-toplevel")));
                List<String> lines = Arrays.asList(result.text().split("\r?\n", -1));
                String gitDir = at(lines, 0);
                String commonDir = at(lines, 1);
                String topLevel = at(lines, 2);
                if (isEmpty(gitDir) || isEmpty(commonDir)) return null;

                return new Repository(
                        topLevel != null && !topLevel.isEmpty() ? resolvePath(cwd, topLevel) : cwd,
                        resolvePath(cwd, gitDir),
                        resolvePath(cwd, commonDir));
            });
        }

        private Effect<String, Object> stamp(String target) {
            return fs.stat(target)
                    .map(info -> joinColon(
                            info.type(),
                            info.ino(),
                            info.size(),
                            info.mtime() == null ? null : info.mtime().toEpochMilli()))
                    .orElseSucceed("missing");
        }

        private Effect<String, Object> readText(String target) {
            return fs.readFileStringSafe(target).orElseSucceed(null);
        }

        // Covers linked worktrees (gitdir file + commondir), HEAD and the ref it points at,
        // loose/packed/reftable refs, repository/worktree/global/XDG/system config, and the
        // cached `opencode` project id, so external `git init`, a first commit or `git remote`
        // edits change the stamp.
        private Effect<String, Object> fingerprint(String dotGit) {
            return Eff.gen(() -> {
                FsUtil.FileInfo dot = Eff.await(fs.stat(dotGit).orElseSucceed(null));
                if (dot == null || (!"File".equals(dot.type()) && !"Directory".equals(dot.type()))) return null;
                String gitFile;
                if ("File".equals(dot.type())) {
                    String text = Eff.await(readText(dotGit));
                    gitFile = matchGroup(GITDIR, text);
                    if (gitFile != null) gitFile = gitFile.strip();
                } else {
                    gitFile = "";
                }
                if (gitFile == null) return null;
                String gitDir = gitFile.isEmpty()
                        ? dotGit
                        : Eff.await(fs.resolve(resolve(dirname(dotGit), gitFile)));
                String commondir = trimOrNull(Eff.await(readText(join(gitDir, "commondir"))));
                String commonDir = commondir != null && !commondir.isEmpty()
                        ? Eff.await(fs.resolve(resolve(gitDir, commondir)))
                        : gitDir;
                String head = trimOrNull(Eff.await(readText(join(gitDir, "HEAD"))));
                if (head == null) return null;
                String ref = head.startsWith("ref:") ? head.substring(4).strip() : null;

                String home = firstNonEmpty(System.getenv("HOME"), System.getProperty("user.home"));
                boolean nosystem = List.of("1", "true", "yes", "on")
                        .contains(orEmpty(System.getenv("GIT_CONFIG_NOSYSTEM")).toLowerCase());
                List<String> files = new ArrayList<>();
                files.add(join(gitDir, "HEAD"));
                files.add(join(commonDir, "config"));
                files.add(join(commonDir, "config.worktree"));
                files.add(join(gitDir, "config.worktree"));
                files.add(join(commonDir, "packed-refs"));
                files.add(join(commonDir, "reftable", "tables.list"));
                files.add(join(commonDir, "opencode"));
                if (ref != null) {
                    files.add(join(commonDir, ref));
                    files.add(join(gitDir, ref));
                }
                files.add(firstNonEmpty(System.getenv("GIT_CONFIG_GLOBAL"), join(home, ".gitconfig")));
                files.add(join(firstNonEmpty(System.getenv("XDG_CONFIG_HOME"), join(home, ".config")), "git", "config"));
                if (!nosystem) files.add(firstNonEmpty(System.getenv("GIT_CONFIG_SYSTEM"), "/etc/gitconfig"));

                List<String> all = new ArrayList<>();
                all.add(dotGit);
                all.addAll(files);
                List<String> stamps = Eff.await(Effect.forEach(all, this::stamp, Effect.ForEachOptions.unbounded()));
                List<String> parts = new ArrayList<>();
                parts.add(gitDir);
                parts.add(commonDir);
                parts.add(head);
                parts.addAll(files);
                parts.addAll(stamps);
                return String.join("\0", parts);
            });
        }

        private Effect<Result, Object> run(String cwd, List<String> args) {
            return execute(cwd, args).orElseSucceed(new Result(1, "", "", false));
        }

        private Effect<Result, Object> command(String cwd, List<String> args) {
            return execute(cwd, args).mapError(cause -> new CommandError(args, null, cause));
        }

        private Effect<String, Object> remote(Repository repository, String name) {
            return Eff.gen(() -> {
                List<String> args = List.of("remote", "get-url", name);
                Result result = Eff.await(command(repository.worktree(), args));
                // Exit 2: no such remote.
                if (result.exitCode() == 2) return null;
                if (result.exitCode() != 0) return Eff.await(Effect.fail(new CommandError(args, result.exitCode(), null)));
                return emptyToNull(result.text().strip());
            });
        }

        private Effect<List<String>, Object> roots(Repository repository) {
            return Eff.gen(() -> {
                List<String> args = List.of("rev-list", "--max-parents=0", "HEAD");
                Result result = Eff.await(command(repository.worktree(), args));
                if (result.exitCode() == 0) {
                    return Arrays.stream(result.text().split("\n"))
                            .map(String::strip)
                            .filter(item -> !item.isEmpty())
                            .sorted()
                            .toList();
                }
                // `rev-parse -q --verify` exits 1 only when HEAD doesn't resolve, i.e. it is unborn.
                Result verify = Eff.await(command(repository.worktree(), List.of("rev-parse", "-q", "--verify", "HEAD")));
                if (verify.exitCode() == 1) return List.of();
                return Eff.await(Effect.fail(new CommandError(args, result.exitCode(), null)));
            });
        }

        private Effect<String, Object> head(Repository repository) {
            return Eff.gen(() -> {
                Result result = Eff.await(run(repository.worktree(), List.of("rev-parse", "HEAD")));
                if (result.exitCode() != 0) return null;
                return emptyToNull(result.text().strip());
            });
        }

        private Effect<String, Object> branch(Repository repository) {
            return Eff.gen(() -> {
                Result result = Eff.await(run(repository.worktree(), List.of("symbolic-ref", "--quiet", "--short", "HEAD")));
                if (result.exitCode() != 0) return null;
                return emptyToNull(result.text().strip());
            });
        }

        private Effect<String, Object> remoteHead(Repository repository, String remoteName) {
            return Eff.gen(() -> {
                Result result = Eff.await(run(repository.worktree(), List.of("symbolic-ref", "refs/remotes/" + remoteName + "/HEAD")));
                if (result.exitCode() != 0) return null;
                String text = result.text().strip();
                return emptyToNull(text.replaceFirst("^" + Pattern.quote("refs/remotes/" + remoteName + "/"), ""));
            });
        }

        /** Runs a Git command whose failure is an {@link OperationError}. */
        private Effect<Void, Object> operation(String operation, String directory, List<String> args) {
            return Eff.gen(() -> {
                Result result = Eff.await(execute(directory, args).mapError(spawnFailure(operation, directory)));
                if (result.exitCode() == 0) return null;
                return Eff.await(Effect.fail(commandFailure(operation, directory, result.text(), result.stderr())));
            });
        }

        private Effect<Repository, Object> clone(CloneInput input) {
            return Eff.gen(() -> {
                List<String> args = new ArrayList<>(List.of("clone", "--depth", "100"));
                if (input.branch() != null && !input.branch().isEmpty()) {
                    args.add("--branch");
                    args.add(input.branch());
                }
                args.add("--");
                args.add(input.remote());
                args.add(input.directory());
                Eff.await(operation("clone", dirname(input.directory()), args));
                Repository repository = Eff.await(discover(input.directory()));
                if (repository != null) return repository;
                return Eff.await(Effect.fail(new OperationError(
                        "clone", input.directory(), "Cloned repository could not be opened", null)));
            });
        }

        private Effect<Void, Object> fetch(Repository repository) {
            return operation("fetch", repository.worktree(), List.of("fetch", "--all", "--prune"));
        }

        private Effect<Void, Object> fetchBranch(Repository repository, RemoteBranch input) {
            String remoteName = input.remote() != null ? input.remote() : "origin";
            return operation("fetch", repository.worktree(), List.of(
                    "fetch",
                    remoteName,
                    "+refs/heads/" + input.branch() + ":refs/remotes/" + remoteName + "/" + input.branch()));
        }

        private Effect<Void, Object> checkout(Repository repository, RemoteBranch input) {
            String remoteName = input.remote() != null ? input.remote() : "origin";
            return operation("checkout", repository.worktree(), List.of(
                    "checkout", "-B", input.branch(), remoteName + "/" + input.branch()));
        }

        private Effect<Void, Object> reset(Repository repository, String revision) {
            return operation("reset", repository.worktree(), List.of("reset", "--hard", revision));
        }

        private static List<String> repositoryArgs(Repository repository, List<String> args) {
            List<String> out = new ArrayList<>(List.of("--git-dir", repository.gitDirectory(), "--work-tree", repository.worktree()));
            out.addAll(args);
            return out;
        }

        private Effect<AppProcess.RunResult, Object> repositoryRun(
                String operationName, Repository repository, List<String> args, RepositoryOptions options) {
            Map<String, String> env = options == null ? null : options.env();
            if (options != null && options.index() != null) {
                env = new LinkedHashMap<>(env == null ? Map.of() : env);
                env.put("GIT_INDEX_FILE", options.index());
            }
            return proc.run(
                            new AppProcess.Command(
                                    GitExecutable.gitExecutable.get(),
                                    repositoryArgs(repository, args),
                                    repository.worktree(),
                                    env,
                                    true,
                                    null),
                            new AppProcess.RunOptions(
                                    options == null ? null : options.stdin(),
                                    options == null ? null : options.maxOutputBytes()))
                    .mapError(spawnFailure(operationName, repository.worktree()));
        }

        private Effect<Result, Object> repositoryOperation(
                String operationName, Repository repository, List<String> args, RepositoryOptions options) {
            return Eff.gen(() -> {
                AppProcess.RunResult result = Eff.await(repositoryRun(operationName, repository, args, options));
                String text = utf8(result.stdout());
                String stderr = utf8(result.stderr());
                if (result.exitCode() == 0) return new Result(0, text, stderr, result.stdoutTruncated());
                return Eff.await(Effect.fail(commandFailure(operationName, repository.worktree(), text, stderr)));
            });
        }

        private static RepositoryOptions stdinOptions(Object stdin, String index) {
            return new RepositoryOptions(stdin, null, null, index);
        }

        private static RepositoryOptions indexOptions(String index) {
            return new RepositoryOptions(null, null, null, index);
        }

        /**
         * On Windows, Git exits non-zero instead of reusing a loose object that another process is finalizing at the
         * same moment. Objects are content-addressed, so one of at most two retries finds that copy in place. Only a Git
         * exit is retried, never a failure to start Git, and other platforms fail on the first attempt.
         */
        private static <A> Effect<A, Object> retryConcurrentObjectWrite(Effect<A, Object> effect) {
            if (!isWindows()) return effect;
            return retry(effect, 2, java.time.Duration.ofMillis(50), error -> ((OperationError) error).cause() == null);
        }

        /** Upstream {@code Effect.retry({ times, schedule: Schedule.spaced(delay), while })}. */
        private static <A> Effect<A, Object> retry(Effect<A, Object> effect, int times, java.time.Duration delay, Predicate<Object> whileError) {
            return Eff.gen(() -> {
                int attempts = 0;
                while (true) {
                    Exit<A, Object> exit = Eff.await(effect.<Object>exit());
                    if (exit instanceof Exit.Success<A, Object> success) return success.value();
                    if (exit instanceof Exit.Failure<A, Object> failure
                            && attempts < times
                            && whileError.test(failure.error())) {
                        attempts++;
                        Eff.await(Effect.sleep(delay));
                        continue;
                    }
                    if (exit instanceof Exit.Failure<A, Object> failed) return Eff.await(Effect.fail(failed.error()));
                    return Eff.await(Effect.die(((Exit.Die<A, Object>) exit).defect()));
                }
            });
        }

        /**
         * A new store is initialized in a temporary sibling directory and renamed into place, so processes racing to
         * create the same store never observe or write a half-initialized one; the loser discards its copy and adopts
         * the winner's.
         */
        private Effect<Repository, Object> create(CreateInput input) {
            return Eff.gen(() -> {
                Repository repository = new Repository(input.worktree(), input.gitDirectory(), input.gitDirectory());
                if (Eff.await(fs.existsSafe(join(input.gitDirectory(), "HEAD")))) {
                    Eff.await(initRepository(input.worktree(), input.gitDirectory(), input.gitDirectory(), input.seed()));
                    return repository;
                }
                String temporaryDirectory = input.gitDirectory() + ".init-" + uniqueSuffix();
                Eff.await(Effect.<Void, Object>gen(() -> {
                    Eff.await(initRepository(input.worktree(), input.gitDirectory(), temporaryDirectory, input.seed()));
                    Exit<Void, Object> renamed = Eff.await(fs.rename(temporaryDirectory, input.gitDirectory()).exit());
                    if (renamed instanceof Exit.Success<Void, Object>) return null;
                    if (Eff.await(fs.existsSafe(join(input.gitDirectory(), "HEAD")))) return null;
                    return Eff.await(Effect.fail(new OperationError(
                            "create", input.gitDirectory(), "Failed to move Git storage into place", squash(renamed))));
                }).ensuring(fs.remove(temporaryDirectory, true, true).ignore()));
                return repository;
            });
        }

        private Effect<Void, Object> initRepository(String worktree, String gitDirectory, String directory, Repository seed) {
            return Eff.gen(() -> {
                Eff.await(fs.ensureDir(directory).mapError(cause -> createError(gitDirectory, "Failed to create Git storage", cause)));
                Eff.await(repositoryOperation(
                        "create",
                        new Repository(worktree, directory, directory),
                        List.of("init"),
                        null));
                Eff.await(Effect.<Void, Object>gen(() -> {
                    Eff.await(fs.writeFileString(join(directory, snapshotConfigFile), snapshotConfig, null));
                    String config = join(directory, "config");
                    String current = Eff.await(fs.readFileString(config));
                    if (current.contains(snapshotConfigInclude)) return null;
                    Eff.await(fs.writeFileString(
                            config,
                            (current.endsWith("\n") ? "\n" : "\n\n") + snapshotConfigInclude,
                            "a"));
                    return null;
                }).mapError(cause -> createError(gitDirectory, "Failed to configure Git storage", cause)));
                if (seed == null) return null;
                Eff.await(fs.ensureDir(join(directory, "objects", "info"))
                        .mapError(cause -> createError(gitDirectory, "Failed to configure shared Git objects", cause)));
                Eff.await(fs.writeFileString(
                                join(directory, "objects", "info", "alternates"),
                                join(seed.commonDirectory(), "objects") + "\n",
                                null)
                        .mapError(cause -> createError(gitDirectory, "Failed to configure shared Git objects", cause)));
                String index = join(directory, "index");
                Eff.await(seedIndex(
                                new Repository(worktree, directory, directory),
                                seed,
                                index)
                        .catchAll(error -> fs.remove(index, false, true))
                        .ignore());
                return null;
            });
        }

        private static OperationError createError(String gitDirectory, String message, Object cause) {
            return new OperationError("create", gitDirectory, message, cause);
        }

        /**
         * Both commands only read the index, so they never take {@code index.lock}. Two parallel processes beat one
         * combined {@code ls-files -m -o}, whose lstat pass is not threaded like diff-files'.
         */
        private Effect<Changes, Object> listChanges(Repository repository, String scope, String index, String excludeFrom) {
            Function<List<String>, Effect<List<String>, Object>> list = args ->
                    repositoryOperation("refresh", repository, args, indexOptions(index)).map(result ->
                            // Embedded repositories are listed as `dir/`; update-index records them as gitlinks.
                            nuls(result.text()).stream().map(file -> stripTrailingSlash(file)).toList());
            return Eff.gen(() -> {
                List<Effect<List<String>, Object>> both = List.of(
                        list.apply(List.of("diff-files", "--name-only", "-z", "--", literalPathspec(scope))),
                        list.apply(excludeFrom != null
                                ? List.of("ls-files", "--others", "--exclude-from=" + excludeFrom, "--exclude-standard", "-z", "--", literalPathspec(scope))
                                : List.of("ls-files", "--others", "--exclude-standard", "-z", "--", literalPathspec(scope))));
                List<List<String>> results = Eff.await(Effect.forEach(both, effect -> effect, Effect.ForEachOptions.concurrency(2)));
                return new Changes(results.get(0), results.get(1));
            });
        }

        private Effect<List<String>, Object> updateIndex(
                Repository repository,
                Changes changes,
                Repository ignores,
                Long maximumUntrackedFileBytes,
                String index,
                Set<String> excludedInput) {
            return Eff.gen(() -> {
                List<String> candidates = new ArrayList<>(changes.tracked());
                candidates.addAll(changes.untracked());
                if (candidates.isEmpty()) return List.of();
                Set<String> excluded = excludedInput != null
                        ? excludedInput
                        : ignores != null
                                ? Eff.await(ignored(ignores, candidates))
                                : new HashSet<>();
                boolean limited = maximumUntrackedFileBytes != null && maximumUntrackedFileBytes != 0L;
                List<String> skipped = limited
                        ? Eff.await(Effect.forEach(
                                        changes.untracked().stream().filter(item -> !excluded.contains(item)).toList(),
                                        item -> fs.stat(join(repository.worktree(), item))
                                                .map(info -> info.type().equals("File") && info.size() > maximumUntrackedFileBytes
                                                        ? item
                                                        : null)
                                                .orElseSucceed(null),
                                        Effect.ForEachOptions.concurrency(8)))
                                .stream()
                                .filter(item -> item != null)
                                .toList()
                        : List.of();
                Set<String> skip = new HashSet<>(skipped);
                List<String> added = candidates.stream().filter(item -> !excluded.contains(item) && !skip.contains(item)).toList();
                // Untracked paths are not in the index, so only tracked paths that are now ignored need removing.
                List<String> removed = changes.tracked().stream().filter(excluded::contains).toList();
                // update-index takes literal paths, so large lists avoid add's quadratic pathspec matching.
                if (!removed.isEmpty()) {
                    Eff.await(repositoryOperation(
                            "refresh",
                            repository,
                            List.of("update-index", "--force-remove", "-z", "--stdin"),
                            stdinOptions(String.join("\0", removed) + "\0", index)));
                }
                // update-index drops a tracked file replaced by an embedded repository; a second line for the same path,
                // in the same call, records its gitlink. For a path that already is a gitlink the repeat is a no-op.
                List<String> embedded = Eff.await(Effect.forEach(
                                changes.tracked().stream().filter(item -> !excluded.contains(item)).toList(),
                                item -> fs.existsSafe(join(repository.worktree(), item, ".git"))
                                        .map(found -> found ? item : null),
                                Effect.ForEachOptions.concurrency(8)))
                        .stream()
                        .filter(item -> item != null)
                        .toList();
                if (!added.isEmpty()) {
                    List<String> paths = new ArrayList<>(added);
                    paths.addAll(embedded);
                    Eff.await(retryConcurrentObjectWrite(repositoryOperation(
                            "refresh",
                            repository,
                            List.of("update-index", "--add", "--remove", "--replace", "-z", "--stdin"),
                            stdinOptions(String.join("\0", paths) + "\0", index))));
                }
                return skipped;
            });
        }

        private Effect<Set<String>, Object> ignored(Repository repository, List<String> paths) {
            return Eff.gen(() -> {
                if (paths.isEmpty()) return new HashSet<String>();
                AppProcess.RunResult result = Eff.await(repositoryRun(
                        "list_files",
                        repository,
                        List.of("check-ignore", "--no-index", "--stdin", "-z"),
                        stdinOptions(String.join("\0", paths) + "\0", null)));
                // Exit 1: none of the paths are ignored.
                if (result.exitCode() != 0 && result.exitCode() != 1) {
                    String message = utf8(result.stderr()).strip();
                    return Eff.await(Effect.fail(new OperationError(
                            "list_files",
                            repository.worktree(),
                            message.isEmpty() ? "Failed to check ignored paths" : message,
                            null)));
                }
                return new LinkedHashSet<>(nuls(utf8(result.stdout())));
            });
        }

        private Effect<String, Object> writeTree(Repository repository, String index) {
            return Eff.gen(() -> {
                Result result = Eff.await(retryConcurrentObjectWrite(
                        repositoryOperation("write_tree", repository, List.of("write-tree"), indexOptions(index))));
                String tree = result.text().strip();
                if (TREE_ID.matcher(tree).matches()) return TreeID_make(tree);
                return Eff.await(Effect.fail(new OperationError(
                        "write_tree", repository.worktree(), "Invalid tree ID: " + tree, null)));
            });
        }

        private static String indexFile(Repository repository) {
            return join(repository.gitDirectory(), "index");
        }

        /** Git only replaces an index by renaming a new file into place, so every write changes its inode. */
        private Effect<String, Object> indexFingerprint(String file) {
            return fs.stat(file)
                    .map(info -> joinColon(
                            info.ino(),
                            info.size(),
                            info.mtime() == null ? null : info.mtime().toEpochMilli()))
                    .orElseSucceed(null);
        }

        /** A copied index must keep the timestamp Git uses to detect racily clean entries. */
        private Effect<Void, Object> copyIndex(String from, String to) {
            return Eff.gen(() -> {
                FsUtil.FileInfo info = Eff.await(fs.stat(from));
                Eff.await(fs.copyFile(from, to));
                Instant mtime = info.mtime();
                if (mtime != null) {
                    Instant atime = info.atime() != null ? info.atime() : mtime;
                    Eff.await(fs.utimes(to, atime, mtime).ignore());
                }
                return null;
            });
        }

        /**
         * Copy the source index into the store. A split index names a shared index file in its own Git directory, so
         * those files are linked in just long enough to rewrite the copy as a complete index.
         */
        private Effect<Void, Object> seedIndex(Repository store, Repository source, String target) {
            return Eff.gen(() -> {
                Eff.await(copyIndex(join(source.gitDirectory(), "index"), target));
                List<String> shared = Eff.await(fs.readDirectory(source.gitDirectory()))
                        .stream()
                        .filter(entry -> entry.startsWith("sharedindex."))
                        .toList();
                if (shared.isEmpty()) return null;
                return Eff.await(Effect.<Void, Object>gen(() -> {
                    Eff.await(Effect.forEachDiscard(shared, entry -> {
                        String from = join(source.gitDirectory(), entry);
                        String to = join(store.gitDirectory(), entry);
                        return fs.link(from, to).catchAll(error -> fs.copyFile(from, to));
                    }, Effect.ForEachOptions.sequential()));
                    Eff.await(repositoryOperation(
                            "refresh", store, List.of("update-index", "--no-split-index"), indexOptions(target)));
                    return null;
                }).ensuring(Effect.forEachDiscard(shared, entry ->
                        fs.remove(join(store.gitDirectory(), entry), false, true).ignore(),
                        Effect.ForEachOptions.sequential())));
            });
        }

        /**
         * Run index writes against a temporary index, then rename it over the store's index. Processes never contend
         * on {@code index.lock}, an interrupted or killed writer cannot leave a partial index behind, and a stale lock
         * is irrelevant. Git never writes an index in place, it writes a lock file and renames it over the temporary
         * name, so a hard-linked temporary index leaves the store's index untouched; a copy is the fallback when linking
         * fails. The index is only a stat cache over the object store; when writers race, the last rename wins and the
         * next capture reconciles against the worktree.
         */
        private <A> Effect<Installed<A>, Object> withTemporaryIndex(Repository repository, Function<String, Effect<A, Object>> use) {
            return Effect.acquireUseRelease(
                    Eff.gen(() -> {
                        String current = indexFile(repository);
                        String index = temporaryIndex(repository);
                        if (!Eff.await(fs.existsSafe(current))) return index;
                        boolean linked = Eff.await(fs.link(current, index).as(true).orElseSucceed(false));
                        if (linked) return index;
                        Eff.await(copyIndex(current, index).mapError(cause -> new OperationError(
                                "refresh", repository.gitDirectory(), "Failed to prepare a temporary index", cause)));
                        return index;
                    }),
                    index -> Eff.gen(() -> {
                        A value = Eff.await(use.apply(index));
                        String installed = Eff.await(Effect.uninterruptible(Eff.gen(() -> {
                            // Fingerprint before the rename, so a concurrent writer's index can never be paired with this tree.
                            String fingerprint = Eff.await(indexFingerprint(index));
                            boolean renamed = Eff.await(retry(fs.rename(index, indexFile(repository)), 3, java.time.Duration.ofMillis(20), error -> true)
                                    .as(true)
                                    .orElseSucceed(false));
                            return renamed ? fingerprint : null;
                        })));
                        return new Installed<>(value, installed);
                    }),
                    (index, exit) -> fs.remove(index, false, true).ignore());
        }

        private Effect<String, Object> captureTree(CaptureInput input) {
            List<Object> key = Arrays.asList(
                    input.repository().gitDirectory(),
                    input.repository().worktree(),
                    input.scopes(),
                    input.ignores() == null ? null : input.ignores().gitDirectory(),
                    input.maximumUntrackedFileBytes());
            return Eff.gen(() -> {
                String mapKey = keyString(key);
                while (true) {
                    Deferred<String, Object> deferred = Deferred.makeUnsafe();
                    // Check-and-register is one atomic step: upstream's single thread makes it atomic by construction.
                    Deferred<String, Object> pending = pendingCaptures.putIfAbsent(mapKey, deferred);
                    if (pending != null) {
                        Exit<String, Object> exit = Eff.await(Deferred.<String, Object, Object>await(pending).exit());
                        if (exit instanceof Exit.Success<String, Object> || !interruptsOnly(exit)) {
                            return Eff.await(exitEffect(exit));
                        }
                        continue;
                    }
                    Runnable release = () -> pendingCaptures.remove(mapKey, deferred);
                    return Eff.await(UninterruptibleMask.uninterruptibleMask(restore ->
                            restore.apply(captureLocked(input, release)).onExit(exit -> {
                                release.run();
                                return Deferred.done(deferred, exit);
                            })));
                }
            });
        }

        private static String keyString(List<Object> key) {
            return String.valueOf(key);
        }

        private static boolean interruptsOnly(Exit<?, ?> exit) {
            return exit instanceof Exit.Die<?, ?> die && die.defect() instanceof Fiber.Interrupted;
        }

        private static <A> Effect<A, Object> exitEffect(Exit<A, Object> exit) {
            if (exit instanceof Exit.Success<A, Object> success) return Effect.succeed(success.value());
            if (exit instanceof Exit.Failure<A, Object> failure) return Effect.fail(failure.error());
            return Effect.die(((Exit.Die<A, Object>) exit).defect());
        }

        /**
         * Changes are listed against the temporary index they are written to, never the store's index, which another
         * process may replace at any moment. Each tree is therefore exactly its own index plus the worktree changes
         * against it.
         */
        private Effect<String, Object> attemptCapture(CaptureInput input) {
            return Eff.gen(() -> {
                String sourceExclude = input.ignores() != null
                        ? join(input.ignores().commonDirectory(), "info", "exclude")
                        : null;
                String excludeFrom = sourceExclude != null && Eff.await(fs.existsSafe(sourceExclude)) ? sourceExclude : null;
                Installed<String> result = Eff.await(withTemporaryIndex(input.repository(), index -> Eff.gen(() -> {
                    String scanned = Eff.await(indexFingerprint(index));
                    List<Changes> changes = Eff.await(Effect.forEach(
                            input.scopes(),
                            scope -> listChanges(input.repository(), scope, index, excludeFrom),
                            Effect.ForEachOptions.unbounded()));
                    Last last = lastCaptures.get(input.repository().gitDirectory());
                    List<String> untracked = changes.stream().flatMap(change -> change.untracked().stream()).toList();
                    Map<String, String> oversized = oversizedFiles.get(input.repository().gitDirectory());
                    Set<String> stillOversized = new HashSet<>();
                    if (oversized != null) {
                        List<String> candidates = untracked.stream().filter(oversized::containsKey).toList();
                        List<String> confirmed = Eff.await(Effect.forEach(
                                candidates,
                                file -> oversizedStamp(input, file).map(current ->
                                        current != null && current.equals(oversized.get(file)) ? file : null),
                                Effect.ForEachOptions.concurrency(8)));
                        confirmed.stream().filter(file -> file != null).forEach(stillOversized::add);
                    }
                    // Paths the source ignores are listed as untracked on every scan; they leave the index unchanged.
                    Set<String> excluded = null;
                    if (scanned != null
                            && last != null
                            && scanned.equals(last.fingerprint())
                            && changes.stream().allMatch(change -> change.tracked().isEmpty())) {
                        excluded = input.ignores() != null
                                ? Eff.await(ignored(input.ignores(), untracked.stream().filter(file -> !stillOversized.contains(file)).toList()))
                                : new HashSet<>();
                    }
                    if (last != null && excluded != null) {
                        Set<String> excludedNow = excluded;
                        boolean allExcluded = untracked.stream().allMatch(file -> excludedNow.contains(file) || stillOversized.contains(file));
                        if (allExcluded) return last.tree();
                    }
                    List<String> skipped = new ArrayList<>();
                    for (Changes change : changes) {
                        skipped.addAll(Eff.await(updateIndex(
                                input.repository(),
                                change,
                                input.ignores(),
                                input.maximumUntrackedFileBytes(),
                                index,
                                excluded)));
                    }
                    Map<String, String> next = new LinkedHashMap<>();
                    List<Map.Entry<String, String>> stamps = Eff.await(Effect.forEach(
                            skipped,
                            file -> oversizedStamp(input, file).map(value -> Map.entry(file, value == null ? "" : value)),
                            Effect.ForEachOptions.concurrency(8)));
                    for (Map.Entry<String, String> entry : stamps) {
                        if (oversizedStampPresent(entry.getValue())) next.put(entry.getKey(), entry.getValue());
                    }
                    oversizedFiles.put(input.repository().gitDirectory(), next);
                    return Eff.await(writeTree(input.repository(), index));
                })));
                if (result.installed() != null) {
                    lastCaptures.put(input.repository().gitDirectory(), new Last(result.installed(), result.value()));
                } else {
                    lastCaptures.remove(input.repository().gitDirectory());
                }
                return result.value();
            });
        }

        /** Empty values mark a file whose stamp is undefined (not oversized), so they are not recorded. */
        private static boolean oversizedStampPresent(String stamp) {
            return !stamp.isEmpty();
        }

        private Effect<String, Object> oversizedStamp(CaptureInput input, String file) {
            return fs.stat(join(input.repository().worktree(), file))
                    .map(info -> input.maximumUntrackedFileBytes() != null
                                    && input.maximumUntrackedFileBytes() != 0L
                                    && info.type().equals("File")
                                    && info.size() > input.maximumUntrackedFileBytes()
                            ? info.size() + ":" + (info.mtime() == null ? "undefined" : String.valueOf(info.mtime().toEpochMilli()))
                            : null)
                    .orElseSucceed(null);
        }

        /**
         * Callers queued behind a running capture share the next one, which starts after they all asked, so it still
         * sees every change made before each call.
         */
        private Effect<String, Object> captureLocked(CaptureInput input, Runnable onStart) {
            return locks.withLock(input.repository().gitDirectory(), Eff.gen(() -> {
                onStart.run();
                if (preparedStores.add(input.repository().gitDirectory())) {
                    Eff.await(sweepTemporaryIndexes(input.repository()));
                    Eff.await(ensureSnapshotConfig(input.repository()));
                }
                return Eff.await(attemptCapture(input).catchAll(error -> Eff.gen(() -> {
                    if (!Eff.await(isIndexUnreadable(input.repository()))) return Eff.await(Effect.fail(error));
                    Eff.await(Effect.logWarning("rebuilding unreadable snapshot index in "
                            + input.repository().gitDirectory() + ": " + messageOf(error)));
                    Eff.await(rebuildIndex(input.repository(), input.ignores()));
                    return Eff.await(attemptCapture(input));
                })));
            }));
        }

        /**
         * Only an index Git itself cannot read is rebuilt, decided by exit status rather than by localized messages.
         * Other failures, such as an unreadable worktree file or a process that could not start, surface unchanged.
         */
        private Effect<Boolean, Object> isIndexUnreadable(Repository repository) {
            return Eff.gen(() -> {
                if (!Eff.await(fs.existsSafe(indexFile(repository)))) return false;
                return Eff.await(repositoryOperation(
                                "refresh",
                                repository,
                                List.of("ls-files", "-z", "--", literalPathspec(".opencode-probe")),
                                null)
                        .match(error -> ((OperationError) error).cause() == null, success -> false));
            });
        }

        private Effect<Void, Object> rebuildIndex(Repository repository, Repository source) {
            return Eff.gen(() -> {
                lastCaptures.remove(repository.gitDirectory());
                String temporary = temporaryIndex(repository);
                // The source's stat cache and cache-tree spare recovery from rehashing every tracked file.
                boolean copied = false;
                if (source != null) {
                    copied = Eff.await(seedIndex(repository, source, temporary).as(true).orElseSucceed(false));
                }
                Effect<Void, Object> action = copied
                        ? fs.rename(temporary, indexFile(repository))
                        : fs.remove(indexFile(repository), false, true);
                Eff.await(action.ignore().ensuring(fs.remove(temporary, false, true).ignore()));
                return null;
            });
        }

        // Stores created by earlier releases would otherwise keep their original settings; only OpenCode's include file
        // is rewritten, never `config`.
        private Effect<Void, Object> ensureSnapshotConfig(Repository repository) {
            return Eff.gen(() -> {
                String file = join(repository.gitDirectory(), snapshotConfigFile);
                String current = Eff.await(fs.readFileStringSafe(file).orElseSucceed(null));
                if (current == null || current.equals(snapshotConfig)) return null;
                // Concurrent Git processes must never read a partially written file.
                String temporary = file + "." + uniqueSuffix();
                Eff.await(fs.writeFileString(temporary, snapshotConfig, null)
                        .andThen(fs.rename(temporary, file))
                        .ignore()
                        .ensuring(fs.remove(temporary, false, true).ignore()));
                return null;
            });
        }

        private String temporaryIndex(Repository repository) {
            return join(repository.gitDirectory(), temporaryIndexPrefix + System.currentTimeMillis() + "-" + uniqueSuffix());
        }

        /**
         * Temporary indexes left by killed processes. Age comes from the creation time in the name, because a
         * hard-linked index keeps the store index's old mtime; live captures finish long before the cutoff.
         */
        private Effect<Void, Object> sweepTemporaryIndexes(Repository repository) {
            return Eff.gen(() -> {
                long cutoff = System.currentTimeMillis() - 60L * 60L * 1000L;
                List<String> entries = Eff.await(fs.readDirectory(repository.gitDirectory()).orElseSucceed(List.of()));
                List<String> stale = entries.stream()
                        .filter(entry -> entry.startsWith(temporaryIndexPrefix)
                                && jsNumber(entry.substring(temporaryIndexPrefix.length()).split("-", -1)[0]) < cutoff)
                        .toList();
                Eff.await(Effect.forEachDiscard(
                        stale,
                        entry -> fs.remove(join(repository.gitDirectory(), entry), false, true).ignore(),
                        Effect.ForEachOptions.unbounded()));
                return null;
            });
        }

        private Effect<List<String>, Object> treeFiles(Repository repository, String from, String to) {
            // Undo needs both paths of a rename, not only its destination.
            return repositoryOperation("list_files", repository, List.of("diff", "--name-only", "--no-renames", "-z", from, to), null)
                    .map(result -> nuls(result.text()));
        }

        private Effect<List<FileDiff.Info>, Object> treeDiff(
                Repository repository,
                String from,
                String to,
                Integer context,
                List<String> paths,
                Long maxTotalPatchBytes) {
            return Eff.gen(() -> {
                if (paths != null && paths.isEmpty()) return List.of();
                List<List<String>> groups = paths != null ? pathGroups(paths) : Arrays.asList((List<String>) null);
                List<FileDiff.Info> diffs = new ArrayList<>();
                long patchBudget = maxTotalPatchBytes != null ? maxTotalPatchBytes : Patch.MAX_TOTAL_PATCH_BYTES;
                for (List<String> group : groups) {
                    Groups diffGroup = Eff.await(diffGroup(repository, from, to, context, group, patchBudget));
                    diffs.addAll(diffGroup.diffs());
                    patchBudget = diffGroup.truncated() ? 0L : patchBudget - diffGroup.patchBytes();
                }
                return diffs;
            });
        }

        private Effect<Groups, Object> diffGroup(
                Repository repository, String from, String to, Integer context, List<String> paths, long patchBudget) {
            return Eff.gen(() -> {
                List<String> args = new ArrayList<>(List.of("--no-renames", from, to, "--"));
                if (paths != null) args.addAll(paths);
                // Patch headers have no -z form: unquoted paths keep chunksByFile matching non-ASCII names.
                List<String> nameStatus = new ArrayList<>(List.of("--literal-pathspecs", "diff", "--name-status", "-z"));
                nameStatus.addAll(args);
                List<String> numstat = new ArrayList<>(List.of("--literal-pathspecs", "diff", "--numstat", "-z"));
                numstat.addAll(args);
                List<String> unified = new ArrayList<>(List.of(
                        "--literal-pathspecs", "-c", "core.quotepath=false", "diff", "--no-ext-diff",
                        "--unified=" + (context != null ? context : 3)));
                unified.addAll(args);

                List<Effect<Result, Object>> pieces = List.of(
                        repositoryOperation("diff", repository, nameStatus, null),
                        repositoryOperation("diff", repository, numstat, null),
                        patchBudget > 0
                                ? repositoryOperation("diff", repository, unified, indexOptionsBudget(patchBudget))
                                : Effect.<Result, Object>succeed(new Result(0, "", "", true)));
                List<Result> results = Eff.await(Effect.forEach(pieces, piece -> piece, Effect.ForEachOptions.concurrency(3)));
                Result names = results.get(0);
                Result numbers = results.get(1);
                Result patch = results.get(2);

                List<String> statuses = nuls(names.text());
                List<String> fileNames = new ArrayList<>();
                List<String> statusCodes = new ArrayList<>();
                for (int index = 0; index < statuses.size(); index++) {
                    String file = index + 1 < statuses.size() ? statuses.get(index + 1) : null;
                    if (index % 2 != 0 || file == null || file.isEmpty()) continue;
                    fileNames.add(file);
                    String code = statuses.get(index);
                    statusCodes.add(code.startsWith("A") ? "added" : code.startsWith("D") ? "deleted" : "modified");
                }

                Map<String, long[]> stats = new LinkedHashMap<>();
                Map<String, Boolean> binary = new LinkedHashMap<>();
                for (String line : nuls(numbers.text())) {
                    String[] parts = line.split("\t", -1);
                    if (parts.length < 3 || parts[0].isEmpty() || parts[1].isEmpty()) continue;
                    String file = String.join("\t", Arrays.copyOfRange(parts, 2, parts.length));
                    if (parts[0].equals("-") || parts[1].equals("-")) {
                        binary.put(file, true);
                        stats.put(file, new long[] {0, 0});
                    } else {
                        binary.put(file, false);
                        stats.put(file, new long[] {(long) jsNumber(parts[0]), (long) jsNumber(parts[1])});
                    }
                }

                List<FileDiff.Info> diffs = new ArrayList<>();
                List<String> patchFiles = fileNames;
                Map<String, String> patches = Patch.chunksByFile(
                        new Patch.PatchText(patch.text(), patch.truncated()),
                        index -> index < patchFiles.size() ? Optional.of(patchFiles.get(index)) : Optional.empty());
                for (int index = 0; index < fileNames.size(); index++) {
                    String file = fileNames.get(index);
                    long[] stat = stats.get(file);
                    boolean isBinary = Boolean.TRUE.equals(binary.get(file));
                    String text = isBinary
                            ? ""
                            : patches.getOrDefault(file, Patch.emptyPatch(file));
                    diffs.add(new FileDiff.Info(
                            file,
                            text,
                            stat == null ? 0L : stat[0],
                            stat == null ? 0L : stat[1],
                            statusCodes.get(index),
                            null));
                }
                return new Groups(diffs, patch.text().getBytes(StandardCharsets.UTF_8).length, patch.truncated());
            });
        }

        private static RepositoryOptions indexOptionsBudget(long budget) {
            return new RepositoryOptions(null, null, budget, null);
        }

        private Effect<Boolean, Object> hasEntry(Repository repository, String tree, String file) {
            return Eff.gen(() -> {
                String text = Eff.await(repositoryOperation(
                        "restore", repository, List.of("ls-tree", "-z", tree, "--", literalPathspec(file)), null)).text();
                if (text.endsWith("\0")) text = text.substring(0, text.length() - 1);
                if (text.isEmpty()) return false;
                if (!TREE_ENTRY.matcher(text).find()) {
                    return Eff.await(Effect.fail(new OperationError(
                            "restore", repository.worktree(), "Invalid tree entry for " + file, null)));
                }
                return true;
            });
        }

        private Effect<Void, Object> removePath(Repository repository, String file) {
            return fs.remove(join(repository.worktree(), file), true, true).mapError(
                    cause -> new OperationError("restore", repository.worktree(), "Failed to remove " + file, cause));
        }

        private Effect<Set<String>, Object> pathsInTree(Repository repository, String tree, List<String> files) {
            return Eff.gen(() -> {
                List<String> pathspecs = files.stream().map(Git::literalPathspec).toList();
                long total = 0;
                for (String pathspec : pathspecs) total += pathspec.length() + 1;
                boolean fits = total <= argumentBudget;
                List<String> args = fits
                        ? concatArgs(List.of("ls-tree", "-z", tree, "--"), pathspecs)
                        : List.of("ls-tree", "-r", "-t", "-z", "--full-tree", tree);
                Result result = Eff.await(repositoryOperation("restore", repository, args, null));
                Set<String> listed = new LinkedHashSet<>();
                for (String record : nuls(result.text())) {
                    Matcher match = TREE_RECORD.matcher(record);
                    if (!match.matches()) {
                        return Eff.await(Effect.fail(new OperationError(
                                "restore", repository.worktree(), "Invalid tree entry: " + record, null)));
                    }
                    listed.add(match.group(1));
                }
                return listed;
            });
        }

        /** Batched paths cost one ls-tree and one checkout per source tree instead of two processes per file. */
        private Effect<Void, Object> restore(Repository repository, Map<String, String> files) {
            return locks.withLock(repository.gitDirectory(), Eff.gen(() -> {
                if (files.isEmpty()) return null;
                List<String> paths = new ArrayList<>(files.keySet());
                if (!canBatchRestore(paths)) {
                    Eff.await(Effect.forEachDiscard(new ArrayList<>(files.entrySet()), entry -> Eff.gen(() -> {
                        String file = entry.getKey();
                        String tree = entry.getValue();
                        if (!Eff.await(hasEntry(repository, tree, file))) return Eff.await(removePath(repository, file));
                        Eff.await(withTemporaryIndex(repository, index -> repositoryOperation(
                                "restore",
                                repository,
                                List.of("checkout", tree, "--", literalPathspec(file)),
                                indexOptions(index))));
                        return null;
                    }), Effect.ForEachOptions.sequential()));
                    return null;
                }
                Map<String, List<String>> groups = new LinkedHashMap<>();
                for (Map.Entry<String, String> entry : files.entrySet()) {
                    groups.computeIfAbsent(entry.getValue(), k -> new ArrayList<>()).add(entry.getKey());
                }
                List<Plan> plan = new ArrayList<>();
                for (Map.Entry<String, List<String>> group : groups.entrySet()) {
                    Set<String> present = Eff.await(pathsInTree(repository, group.getKey(), group.getValue()));
                    plan.add(new Plan(
                            group.getKey(),
                            group.getValue().stream().filter(present::contains).toList(),
                            group.getValue().stream().filter(file -> !present.contains(file)).toList()));
                }
                // Checkouts go first, so one failing removal cannot stop the other files from being restored.
                List<Plan> checkouts = plan.stream().filter(item -> !item.present().isEmpty()).toList();
                if (!checkouts.isEmpty()) {
                    Eff.await(withTemporaryIndex(repository, index -> Effect.forEachDiscard(
                            checkouts,
                            item -> repositoryOperation(
                                    "restore",
                                    repository,
                                    List.of("checkout", item.tree(), "--pathspec-from-file=-", "--pathspec-file-nul"),
                                    stdinOptions(
                                            item.present().stream().map(Git::literalPathspec).reduce((a, b) -> a + "\0" + b).orElse("") + "\0",
                                            index)),
                            Effect.ForEachOptions.sequential())));
                }
                List<String> absent = plan.stream().flatMap(item -> item.absent().stream()).toList();
                Eff.await(Effect.forEachDiscard(
                        absent,
                        file -> removePath(repository, file),
                        Effect.ForEachOptions.concurrency(16)));
                return null;
            }));
        }

        /**
         * Snapshot trees have no refs, so Git's own repack and prune would treat every snapshot as garbage. Packing
         * instead hands pack-objects an explicit list of every loose object (and, when combining, every object in the
         * old packs), checks the new index lists all of them, and only then deletes the loose copies and the combined
         * packs. Nothing is pruned, and objects are never delegated to the source repository through alternates.
         */
        private Effect<Void, Object> packObjects(Repository repository, Integer looseLimit, Integer packLimit) {
            return Eff.gen(() -> {
                String objects = join(repository.gitDirectory(), "objects");
                String packDirectory = join(objects, "pack");
                List<Loose> loose = Eff.await(looseObjects(objects));
                List<String> packs = Eff.await(localPacks(packDirectory));
                boolean combinePacks = packs.size() >= (packLimit != null ? packLimit : packCountLimit);
                if (loose.size() < (looseLimit != null ? looseLimit : looseObjectLimit) && !combinePacks) return null;
                Eff.await(withPackLock(repository, Eff.gen(() -> {
                    Eff.await(sweepTemporaryPacks(packDirectory));
                    List<Combined> combined = new ArrayList<>();
                    if (combinePacks) {
                        for (String pack : packs) {
                            combined.add(new Combined(pack, Eff.await(packIndex(repository, join(packDirectory, pack + ".idx")))));
                        }
                    }
                    Set<String> objectIdSet = new LinkedHashSet<>();
                    for (Loose item : loose) objectIdSet.add(item.oid());
                    for (Combined item : combined) objectIdSet.addAll(item.oids());
                    List<String> objectIds = new ArrayList<>(objectIdSet);
                    if (objectIds.isEmpty()) return null;
                    String packed = Eff.await(repositoryOperation(
                                    "pack",
                                    repository,
                                    List.of(
                                            "-c", "pack.threads=2",
                                            "-c", "pack.windowMemory=64m",
                                            "pack-objects", "-q", "--non-empty",
                                            join(packDirectory, "pack")),
                                    stdinOptions(String.join("\n", objectIds) + "\n", null)))
                            .text();
                    List<String> newPacks = Arrays.stream(packed.split("\n"))
                            .map(String::strip)
                            .filter(line -> !line.isEmpty())
                            .toList();
                    Set<String> packedIds = new HashSet<>();
                    for (String name : newPacks) {
                        packedIds.addAll(Eff.await(packIndex(repository, join(packDirectory, "pack-" + name + ".idx"))));
                    }
                    List<String> missing = objectIds.stream().filter(oid -> !packedIds.contains(oid)).toList();
                    if (!missing.isEmpty()) {
                        return Eff.await(Effect.fail(new OperationError(
                                "pack",
                                repository.gitDirectory(),
                                "Packed " + packedIds.size() + " objects but " + missing.size() + " are missing; nothing was removed",
                                null)));
                    }
                    // Deletion is quick and must not stop halfway, which could strand a pack without its index.
                    Eff.await(Effect.uninterruptible(Eff.gen(() -> {
                        Eff.await(Effect.forEachDiscard(
                                loose,
                                item -> fs.remove(item.file(), false, true).ignore(),
                                Effect.ForEachOptions.concurrency(16)));
                        Set<String> newPackNames = new HashSet<>();
                        for (String name : newPacks) newPackNames.add("pack-" + name);
                        List<Combined> stale = combined.stream().filter(item -> !newPackNames.contains(item.pack())).toList();
                        Eff.await(Effect.forEachDiscard(stale, item -> Effect.forEachDiscard(
                                List.of(".idx", ".pack", ".rev", ".bitmap", ".mtimes"),
                                extension -> fs.remove(join(packDirectory, item.pack() + extension), false, true).ignore(),
                                Effect.ForEachOptions.sequential()), Effect.ForEachOptions.sequential()));
                        return null;
                    })));
                    return null;
                })));
                return null;
            });
        }

        private Effect<List<Loose>, Object> looseObjects(String objects) {
            return Eff.gen(() -> {
                List<String> fanout = Eff.await(fs.readDirectory(objects).orElseSucceed(List.of())).stream()
                        .filter(entry -> LOOSE_PREFIX.matcher(entry).matches())
                        .toList();
                List<List<Loose>> listed = Eff.await(Effect.forEach(
                        fanout,
                        prefix -> fs.readDirectory(join(objects, prefix)).orElseSucceed(List.of()).map(entries ->
                                entries.stream()
                                        .filter(entry -> LOOSE_OID.matcher(entry).matches())
                                        .map(entry -> new Loose(prefix + entry, join(objects, prefix, entry)))
                                        .toList()),
                        Effect.ForEachOptions.concurrency(16)));
                return listed.stream().flatMap(List::stream).toList();
            });
        }

        // Packs with a .keep marker or a promisor file belong to someone else's policy and are left alone.
        private Effect<List<String>, Object> localPacks(String directory) {
            return Eff.gen(() -> {
                Set<String> entries = new LinkedHashSet<>(Eff.await(fs.readDirectory(directory).orElseSucceed(List.of())));
                List<String> out = new ArrayList<>();
                for (String entry : entries) {
                    if (!entry.startsWith("pack-") || !entry.endsWith(".pack")) continue;
                    String pack = entry.substring(0, entry.length() - ".pack".length());
                    if (entries.contains(pack + ".idx") && !entries.contains(pack + ".keep") && !entries.contains(pack + ".promisor")) {
                        out.add(pack);
                    }
                }
                return out;
            });
        }

        private Effect<List<String>, Object> packIndex(Repository repository, String file) {
            return Eff.gen(() -> {
                byte[] bytes = Eff.await(fs.readFile(file).mapError(cause -> new OperationError(
                        "pack", repository.gitDirectory(), "Failed to read " + file, cause)));
                List<String> parsed = packIndexObjectIDs(bytes);
                if (parsed != null) return parsed;
                Result result = Eff.await(repositoryOperation("pack", repository, List.of("show-index"), stdinOptions(bytes, null)));
                List<String> oids = new ArrayList<>();
                for (String line : result.text().split("\n")) {
                    String[] parts = line.split(" ", -1);
                    if (parts.length > 1 && !parts[1].isEmpty()) oids.add(parts[1]);
                }
                return oids;
            });
        }

        /**
         * pack-objects writes tmp_* files and renames them; leftovers mean a killed process. A pack without its index is
         * unreadable to Git, so removing one is lossless; the age cutoff skips a pack whose index is still being renamed.
         */
        private Effect<Void, Object> sweepTemporaryPacks(String directory) {
            return Eff.gen(() -> {
                long cutoff = System.currentTimeMillis() - 60L * 60L * 1000L;
                List<String> entries = Eff.await(fs.readDirectory(directory).orElseSucceed(List.of()));
                Set<String> indexed = new HashSet<>();
                for (String entry : entries) {
                    if (entry.endsWith(".idx")) indexed.add(entry.substring(0, entry.length() - 4));
                }
                List<String> stale = entries.stream()
                        .filter(entry -> entry.startsWith("tmp_")
                                || (entry.startsWith("pack-") && entry.endsWith(".pack")
                                        && !indexed.contains(entry.substring(0, entry.length() - 5))))
                        .toList();
                Eff.await(Effect.forEachDiscard(stale, entry -> fs.stat(join(directory, entry))
                                .flatMap(info -> (info.mtime() == null ? 0L : info.mtime().toEpochMilli()) < cutoff
                                        ? fs.remove(join(directory, entry), false, true)
                                        : Effect.<Object>unit())
                                .ignore(),
                        Effect.ForEachOptions.sequential()));
                return null;
            });
        }

        // Cross-process exclusion: concurrent packing would stay lossless but duplicate work and objects.
        private Effect<Void, Object> withPackLock(Repository repository, Effect<Void, Object> effect) {
            String file = join(repository.gitDirectory(), "opencode-pack.lock");
            return Eff.gen(() -> {
                boolean stale = Eff.await(fs.stat(file)
                        .map(info -> (info.mtime() == null ? 0L : info.mtime().toEpochMilli()) < System.currentTimeMillis() - 60L * 60L * 1000L)
                        .orElseSucceed(false));
                if (stale) Eff.await(fs.remove(file, false, true).ignore());
                boolean acquired = Eff.await(fs.writeFileString(file, String.valueOf(ProcessHandle.current().pid()), "wx")
                        .as(true)
                        .orElseSucceed(false));
                if (!acquired) return null;
                Eff.await(effect.ensuring(fs.remove(file, false, true).ignore()));
                return null;
            });
        }

        private Effect<String, Object> worktreeRun(
                String operation, Repository repository, List<String> args, String worktreeDirectory, String cwd) {
            return Eff.gen(() -> {
                AppProcess.RunResult result = Eff.await(proc.run(
                                new AppProcess.Command(GitExecutable.gitExecutable.get(), args, cwd, null, true, "ignore"),
                                null)
                        .mapError(cause -> new WorktreeError(operation, worktreeDirectory, messageOf(cause), null, cause)));
                if (result.exitCode() == 0) return utf8(result.stdout());
                String stdout = utf8(result.stdout()).strip();
                String stderr = utf8(result.stderr()).strip();
                String message = !stderr.isEmpty() ? stderr : !stdout.isEmpty() ? stdout : "Git failed";
                return Eff.await(Effect.fail(new WorktreeError(
                        operation,
                        worktreeDirectory,
                        message,
                        operation.equals("remove") && WORKTREE_FORCE.matcher(message).find(),
                        null)));
            });
        }

        private Effect<Repository, Object> worktreeCreate(Repository repository, String directory, String ref) {
            return Eff.gen(() -> {
                Eff.await(worktreeRun(
                        "create",
                        repository,
                        List.of("worktree", "add", "--detach", "--", directory, ref != null ? ref : "HEAD"),
                        directory,
                        repository.worktree()));
                Repository created = Eff.await(discover(directory));
                if (created != null) return created;
                return Eff.await(Effect.fail(new WorktreeError(
                        "create", directory, "Created worktree could not be opened", null, null)));
            });
        }

        private Effect<Void, Object> worktreeRemove(Repository repository, String directory, boolean force) {
            List<String> args = new ArrayList<>(List.of("worktree", "remove"));
            if (force) args.add("--force");
            args.add(directory);
            return worktreeRun("remove", repository, args, directory, repository.commonDirectory()).asVoid();
        }

        private Effect<List<Worktree>, Object> worktreeList(Repository repository) {
            return worktreeRun("list", repository, List.of("worktree", "list", "--porcelain"), null, repository.worktree())
                    .map(text -> {
                        List<String> lines = Arrays.stream(text.split("\n"))
                                .filter(line -> line.startsWith("worktree "))
                                .toList();
                        List<Worktree> out = new ArrayList<>();
                        for (int index = 0; index < lines.size(); index++) {
                            String line = lines.get(index);
                            out.add(new Worktree(
                                    resolvePath(repository.worktree(), line.substring("worktree ".length()).strip()),
                                    index == 0 ? "main" : "linked"));
                        }
                        return out;
                    });
        }

        private Effect<Result, Object> execute(String cwd, List<String> args) {
            return proc.run(
                            new AppProcess.Command(GitExecutable.gitExecutable.get(), args, cwd, null, true, "ignore"),
                            null)
                    .map(result -> new Result(
                            result.exitCode(),
                            utf8(result.stdout()),
                            utf8(result.stderr()),
                            result.stdoutTruncated()));
        }

    }

    private static final Pattern GITDIR = Pattern.compile("^gitdir:\\s*(.+)$", Pattern.MULTILINE);
    private static final Pattern TREE_ID = Pattern.compile("^[0-9a-f]{40,64}$");
    private static final Pattern TREE_ENTRY = Pattern.compile("^\\d+\\s+\\w+\\s+[0-9a-f]+\\t");
    private static final Pattern TREE_RECORD = Pattern.compile("^\\d+ \\w+ [0-9a-f]+\\t(.*)$", Pattern.DOTALL);
    private static final Pattern WORKTREE_FORCE = Pattern.compile("contains modified or untracked files|is dirty", Pattern.CASE_INSENSITIVE);
    private static final Pattern LOOSE_PREFIX = Pattern.compile("^[0-9a-f]{2}$");
    private static final Pattern LOOSE_OID = Pattern.compile("^[0-9a-f]{38}$|^[0-9a-f]{62}$");
    private static final Pattern PRINTABLE = Pattern.compile("^[\\x20-\\x7e]+$");

    // ------------------------------------------------------------------ helpers

    private static Object squash(Exit<?, ?> exit) {
        if (exit instanceof Exit.Failure<?, ?> failure) return failure.error();
        if (exit instanceof Exit.Die<?, ?> die) return die.defect();
        return null;
    }

    private static Function<Object, Object> spawnFailure(String operation, String directory) {
        return cause -> new OperationError(operation, directory, messageOf(cause), cause);
    }

    private static OperationError commandFailure(String operation, String directory, String text, String stderr) {
        String message = stderr.strip();
        if (message.isEmpty()) message = text.strip();
        if (message.isEmpty()) message = "Git " + operation + " failed";
        return new OperationError(operation, directory, message, null);
    }

    static String messageOf(Object cause) {
        if (cause instanceof Throwable t) return t.getMessage();
        return String.valueOf(cause);
    }

    /** Split NUL-terminated git output into its records. */
    static List<String> nuls(String text) {
        return Arrays.stream(text.split("\0")).filter(item -> !item.isEmpty()).toList();
    }

    /** Pathspec magic that matches exactly one path, so names with {@code *}, {@code ?}, {@code [}, or a leading {@code :} are not patterns. */
    static String literalPathspec(String file) {
        return ":(literal)" + file;
    }

    /**
     * Paths whose restore operations commute: none inside another, and every segment printable ASCII that no platform
     * rewrites. Git precomposes Unicode, filesystems may fold case, and Windows drops trailing dots and spaces and treats
     * {@code \} and {@code :} specially, so anything else takes the ordered path.
     */
    static boolean canBatchRestore(List<String> files) {
        boolean canonical = files.stream().allMatch(file -> Arrays.stream(file.split("/", -1)).allMatch(part ->
                PRINTABLE.matcher(part).matches() && !part.contains("\\") && !part.contains(":")
                        && !part.endsWith(".") && !part.endsWith(" ")));
        if (!canonical) return false;
        Set<String> folded = new HashSet<>();
        for (String file : files) folded.add(file.toLowerCase());
        if (folded.size() != files.size()) return false;
        return files.stream().allMatch(file -> {
            String[] parts = file.toLowerCase().split("/", -1);
            for (int length = 1; length < parts.length; length++) {
                String prefix = String.join("/", Arrays.copyOfRange(parts, 0, length));
                if (folded.contains(prefix)) return false;
            }
            return true;
        });
    }

    /**
     * Object IDs from a version 2 pack index: magic, version, a 256-entry fan-out table whose last entry is the object
     * count, then the sorted IDs. Returns null for version 1 indexes and for packs with 64-bit offsets (over 2 GiB),
     * whose hash length this size check cannot derive.
     */
    static List<String> packIndexObjectIDs(byte[] bytes) {
        if (bytes.length < 1032) return null;
        java.nio.ByteBuffer view = java.nio.ByteBuffer.wrap(bytes);
        if (view.getInt(0) != 0xff744f63 || view.getInt(4) != 2) return null;
        long count = Integer.toUnsignedLong(view.getInt(8 + 255 * 4));
        double hash = (double) (bytes.length - 1032 - 8 * count) / (double) (count + 2);
        if (hash != 20 && hash != 32) return null;
        int width = (int) hash;
        List<String> out = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            int start = 1032 + index * width;
            out.add(HexFormat.of().formatHex(Arrays.copyOfRange(bytes, start, start + width)));
        }
        return out;
    }

    /**
     * Groups are sorted like Git's output, so groups of file paths concatenate in the order one call prints them. Each
     * path is counted with room for the quotes Windows adds around spaces.
     */
    static List<List<String>> pathGroups(List<String> paths) {
        List<String> sorted = new ArrayList<>(paths);
        sorted.sort(Comparator.comparing((String item) -> item.getBytes(StandardCharsets.UTF_8), Arrays::compareUnsigned));
        List<List<String>> groups = new ArrayList<>();
        long length = 0;
        for (String file : sorted) {
            long cost = file.length() + 3L;
            if (!groups.isEmpty() && length + cost <= argumentBudget) {
                groups.get(groups.size() - 1).add(file);
                length += cost;
            } else {
                List<String> group = new ArrayList<>();
                group.add(file);
                groups.add(group);
                length = cost;
            }
        }
        return groups;
    }

    private static List<String> concatArgs(List<String> head, List<String> tail) {
        List<String> out = new ArrayList<>(head);
        out.addAll(tail);
        return out;
    }

    private static String uniqueSuffix() {
        return ProcessHandle.current().pid() + "-" + Long.toString((long) (Math.random() * Long.MAX_VALUE), 36);
    }

    static String resolvePath(String cwd, String value) {
        String trimmed = value.replaceAll("[\\r\\n]+$", "");
        if (trimmed.isEmpty()) return cwd;
        String normalized = FsUtil.windowsPath(trimmed);
        return resolve(cwd, normalized);
    }

    /** Node's {@code path.resolve(cwd, value)} for POSIX-style and Windows-style inputs. */
    private static String resolve(String cwd, String value) {
        Path path = Path.of(value);
        if (path.isAbsolute()) return path.normalize().toString();
        return Path.of(cwd).resolve(value).normalize().toString();
    }

    /** Node's {@code path.join} over path segments: normalized, separator-aware. */
    static String join(String... parts) {
        List<String> present = Arrays.stream(parts).filter(part -> part != null && !part.isEmpty()).toList();
        if (present.isEmpty()) return ".";
        return Path.of(String.join("/", present)).normalize().toString();
    }

    private static String dirname(String value) {
        Path parent = Path.of(value).getParent();
        if (parent != null) return parent.toString();
        return value.startsWith("/") ? "/" : ".";
    }

    private static String stripTrailingSlash(String file) {
        return file.endsWith("/") ? file.substring(0, file.length() - 1) : file;
    }

    private static String utf8(byte[] bytes) {
        return bytes == null ? "" : new String(bytes, StandardCharsets.UTF_8);
    }

    private static String at(List<String> lines, int index) {
        return index < lines.size() ? lines.get(index) : null;
    }

    private static boolean isEmpty(String value) {
        return value == null || value.isEmpty();
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private static String trimOrNull(String value) {
        return value == null ? null : value.strip();
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String firstNonEmpty(String first, String second) {
        return first != null && !first.isEmpty() ? first : second;
    }

    private static String matchGroup(Pattern pattern, String text) {
        if (text == null) return null;
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static String joinColon(Object... parts) {
        List<String> out = new ArrayList<>();
        for (Object part : parts) out.add(part == null ? "" : String.valueOf(part));
        return String.join(":", out);
    }

    /** Node's {@code Number(text)} for the numeric fields git prints; NaN when not a number. */
    private static double jsNumber(String text) {
        String trimmed = text.strip();
        if (trimmed.isEmpty()) return 0d;
        if (!trimmed.matches("-?\\d+")) return Double.NaN;
        return Double.parseDouble(trimmed);
    }
}
