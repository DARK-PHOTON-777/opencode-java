# m10-core-01 status

core/src/git.ts | packages/core/src/Git.java | done | compile-verified only against throwaway stubs (FsUtil, AppProcess, GitExecutable; kept outside repo). Service groups are nested *Api interfaces on record Interface; node -> Git.layer(); TreeID -> String + TreeID_make; AbsolutePath/RelativePath -> String; Schema.Class -> records; TaggedError -> RuntimeException implements Tagged (error channel typed Object); KeyedMutex, Patch (VcsPatch), FileDiff reuse committed ports. Upstream util deps have no Java yet (see NOTES).
core/src/file-retention.ts | packages/core/src/FileRetention.java | done | FSUtil.stat/remove(path, recursive, force) assumed shape (see NOTES). No upstream test file.
core/src/permission/policy.ts | packages/core/src/permission/Policy.java | done | TS union `Policy` is nested as Policy.Value (cannot nest a type named like the file class). Uses opencode.core.util.Wildcard and schema Machine.Name / Workspace.ID. No upstream test file; only indirectly covered by core/test/permission.test.ts.
core/src/instructions/index.ts | packages/core/src/instructions/Index.java | done | namespace Instructions = class Index (file-named). Option<Json> deltas are Map<String,Object> with Index.NONE for Option.none (effect4j Option.some(null) rejected). Data.taggedEnum -> enums Unavailable/Removed. Decoding uses Schema.decodeUnknownExit so JSON null stays a value.
core/test/git.test.ts | packages/core/test/GitTest.java | partial(20 disabled) | 20/20 cases present (19 it.live + forEach over [0,128]); all @Disabled("needs: util/src/fs-util.ts, util/src/process.ts, util/src/effect/app-node.ts"). Fixtures (test/fixture/git.ts, tmpdir.ts, env.ts) inlined as private helpers; Java cannot mutate process env so withEnv is a pass-through.
core/test/instructions/index.test.ts | packages/core/test/instructions/IndexTest.java | done | 14/14 cases (9 it.effect + 5 test), all pass (javac + junit run).

NOTES
- Count check: GitTest 20 == upstream 20; IndexTest 14 == upstream 14.
- NOT on disk and NOT in any m10 batch (tier 2/4/5, no Java yet): util/src/fs-util.ts, util/src/process.ts, util/src/effect/app-node.ts. Git.java and FileRetention.java assume:
  - opencode.util.FsUtil: nested Interface with up(targets,start,mode), stat(path)->FileInfo(type,ino,size,mtime,atime), readFileStringSafe, readFileString, resolve, existsSafe, ensureDir, writeFileString(path,text,flag|null), rename, remove(path,recursive,force), link, copyFile, utimes, readDirectory, readFile(byte[]); static windowsPath(String); Context.Key Service.
  - opencode.util.AppProcess: records Command(command,args,cwd,env,extendEnv,stdin), RunOptions(stdin,maxOutputBytes), RunResult(exitCode,stdout,stderr,stdoutTruncated); Interface.run(Command,RunOptions); Context.Key Service.
  - opencode.core.util.GitExecutable.gitExecutable() (core/src/util/git-executable.ts, m10-core-00 sibling; not on disk yet).
  Rename at integration if the util port picks other names.
- core/src/schema.ts (m10-core-00) AbsolutePath/RelativePath are not used: Git.java uses String.
- Not committed; no out/ or scripts/ci.sh touched.
