package opencode.core;

import static effect4j.test.Expect.*;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RepositoryTest {
    @Test
    @DisplayName("parses github shorthand and builds an explicit-root cache path")
    void parsesGithubShorthand() {
        var reference = Repository.parseRemote("owner/repo");

        expect(reference).toMatchObject(Map.of(
            "host", "github.com",
            "path", "owner/repo",
            "segments", List.of("owner", "repo"),
            "repo", "repo",
            "remote", "https://github.com/owner/repo.git",
            "label", "owner/repo"));
        expect(Repository.cachePath("/cache", reference)).toBe(Path.of("/cache", "github.com", "owner", "repo").toString());
        expect(Repository.cachePath("/cache", reference, "main"))
            .toBe(Path.of("/cache", "github.com", "owner", "repo@main").toString());
        expect(Repository.cachePath("/cache", reference, "feature/x"))
            .toBe(Path.of("/cache", "github.com", "owner", "repo@feature%2Fx").toString());
        expect(Repository.cacheIdentity(reference)).toBe("github.com/owner/repo");
    }

    @Test
    @DisplayName("parses host path and scp remote references")
    void parsesHostPathAndScp() {
        expect(Repository.parseRemote("gitlab.com/group/repo")).toMatchObject(Map.of(
            "host", "gitlab.com",
            "path", "group/repo",
            "remote", "https://gitlab.com/group/repo.git",
            "label", "gitlab.com/group/repo"));
        expect(Repository.parseRemote("git@github.com:owner/repo.git")).toMatchObject(Map.of(
            "host", "github.com",
            "path", "owner/repo",
            "remote", "git@github.com:owner/repo.git",
            "label", "owner/repo"));
    }

    @Test
    @DisplayName("caches a host with a port under a directory per host part")
    void cachesHostWithPort() {
        expect(Repository.cachePath("/cache", Repository.parseRemote("ssh://git@example.com:2222/owner/repo")))
            .toBe(Path.of("/cache", "example.com", "2222", "owner", "repo").toString());
    }

    @Test
    @DisplayName("keeps local file repositories distinct from remote repositories")
    void keepsLocalFileDistinct() {
        String localPath = Path.of("repo.git").toAbsolutePath().normalize().toString();
        String href = Path.of(localPath).toUri().toString();
        var reference = Repository.parse(href);

        expect(reference).toMatchObject(Map.of("host", "file", "protocol", "file:", "label", localPath));
        expect(reference != null && Repository.isFile(reference)).toBe(true);
        expect(reference != null && Repository.isRemote(reference)).toBe(false);
        expect(() -> Repository.parseRemote(href)).toThrow(Repository.UnsupportedLocalRepositoryError.class);
    }

    @Test
    @DisplayName("rejects unsafe remote references and branches with typed errors")
    void rejectsUnsafe() {
        expect(() -> Repository.parseRemote("not-a-repo")).toThrow(Repository.InvalidReferenceError.class);
        expect(() -> Repository.parseRemote("git@github.com:../../../etc/passwd"))
            .toThrow(Repository.InvalidReferenceError.class);
        expect(() -> Repository.validateBranch("feature/docs.v1")).not.toThrow();
        expect(() -> Repository.validateBranch("-bad")).toThrow(Repository.InvalidBranchError.class);
        expect(() -> Repository.validateBranch("bad..branch")).toThrow(Repository.InvalidBranchError.class);
        expect(() -> Repository.validateBranch("bad branch")).toThrow(Repository.InvalidBranchError.class);
    }

    @ParameterizedTest(name = "rejects {0} because its host contains a relative path segment")
    @DisplayName("rejects %s because its host contains a relative path segment")
    @ValueSource(strings = {
        "..:repo", "git@..:repo", "../owner/repo", "ssh://../repo", "ssh://..:22/repo", "https://%2e%2e/owner/repo", ".:repo"
    })
    void rejectsRelativeHost(String input) {
        expect(() -> Repository.parseRemote(input)).toThrow(Repository.InvalidReferenceError.class);
    }

    @Test
    @DisplayName("compares cache identity independent of input spelling")
    void comparesCacheIdentity() {
        var shorthand = Repository.parseRemote("owner/repo");

        expect(Repository.same(shorthand, Repository.parseRemote("https://github.com/owner/repo.git"))).toBe(true);
        expect(Repository.same(shorthand, Repository.parseRemote("github.com/owner/repo"))).toBe(true);
    }
}
