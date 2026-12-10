package opencode.tools;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SkillTest {
    @TempDir Path dir;

    private Path write(String rel, String text) throws Exception {
        Path p = dir.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, text);
        return p;
    }

    @Test
    void parseAddress() {
        var a = Skill.parseAddress("skill://docs:pdf/references/FORMS.md").orElseThrow();
        assertThat(a.id()).isEqualTo("docs:pdf");
        assertThat(a.file()).isEqualTo("references/FORMS.md");
        assertThat(a.uri()).isEqualTo("skill://docs:pdf/references/FORMS.md");
        assertThat(Skill.parseAddress("skill://docs:pdf/references/").orElseThrow().uri()).isEqualTo("skill://docs:pdf/references");
        assertThat(Skill.parseAddress("skill://docs:pdf/").orElseThrow().uri()).isEqualTo("skill://docs:pdf");
        var folder = Skill.parseAddress("skill://docs:pdf").orElseThrow();
        assertThat(folder.file()).isNull();
        assertThat(folder.uri()).isEqualTo("skill://docs:pdf");
        for (String v : List.of("/skills/pdf/SKILL.md", "skill://", "skill://../x", "skill://pdf/../secret", "skill://pdf/a\\b"))
            assertThat(Skill.parseAddress(v)).as(v).isEmpty();
    }

    @Test
    void parseFilePath() {
        assertThat(Skill.parseFilePath("references/FORMS.md")).contains("references/FORMS.md");
        for (String v : List.of("", ".", "../secret", "a/../../b", "%2e%2e/x", "a#b", "a?b", "/etc/passwd", "C:\\x", "https://x/y", "a\\b"))
            assertThat(Skill.parseFilePath(v)).as(v).isEmpty();
    }

    @Test
    void uriHelpers() {
        assertThat(Skill.uri("a", "b/c")).isEqualTo("skill://a/b/c");
        assertThat(Skill.uri("a", null)).isEqualTo("skill://a");
        assertThat(Skill.isUri("skill://a")).isTrue();
        assertThat(Skill.isUri("/a")).isFalse();
        assertThat(Skill.manifest).isEqualTo("SKILL.md");
    }

    @Test
    void errorsAreTagged() {
        assertThat(new Skill.NotFoundError("x")._tag()).isEqualTo("Skill.NotFoundError");
        assertThat(new Skill.FileNotFoundError("x", "f")._tag()).isEqualTo("Skill.FileNotFoundError");
    }

    @Test
    void registry() {
        var r = new Skill.Registry();
        r.register(new Skill.Info("b", "b", "d", "/b/SKILL.md", "x"));
        r.register(new Skill.Info("a", "a", "d", "/a/SKILL.md", "y"));
        assertThat(r.list()).extracting(Skill.Info::id).containsExactly("b", "a");
        assertThat(r.get("a")).isPresent();
        assertThat(r.get("zz")).isEmpty();
    }

    @Test
    void scansFrontmatterAndSkipsInvalid() throws Exception {
        write("root/pdf/SKILL.md", "---\nname: pdf\ndescription: Work with PDFs\n---\n# PDF\nbody\n");
        write("root/nodesc/SKILL.md", "---\nname: nodesc\n---\nbody");
        write("root/nofm/SKILL.md", "just text");
        write("root/node_modules/x/SKILL.md", "---\nname: x\ndescription: d\n---\n");
        write("root/.git/y/SKILL.md", "---\nname: y\ndescription: d\n---\n");
        var r = SkillScanner.scan(List.of(dir.resolve("root"), dir.resolve("missing")));
        assertThat(r.skills()).hasSize(1);
        var s = r.skills().get(0);
        assertThat(s.id()).isEqualTo("pdf");
        assertThat(s.description()).isEqualTo("Work with PDFs");
        assertThat(s.content().strip()).isEqualTo("# PDF\nbody");
        assertThat(s.path()).endsWith("pdf/SKILL.md");
        assertThat(r.warnings()).hasSize(2);
        assertThat(r.warnings()).anyMatch(w -> w.contains("missing description"));
    }

    @Test
    void firstRootWinsOnDuplicates() throws Exception {
        write("a/one/SKILL.md", "---\nname: dup\ndescription: first\n---\nA");
        write("b/two/SKILL.md", "---\nname: dup\ndescription: second\n---\nB");
        var r = SkillScanner.scan(List.of(dir.resolve("a"), dir.resolve("b")));
        assertThat(r.skills()).hasSize(1);
        assertThat(r.skills().get(0).description()).isEqualTo("first");
        assertThat(r.warnings()).anyMatch(w -> w.contains("Duplicate"));
    }

    @Test
    void invalidYamlSkipped() throws Exception {
        write("r/x/SKILL.md", "---\nname: [oops\ndescription: d\n---\nB");
        var r = SkillScanner.scan(List.of(dir.resolve("r")));
        assertThat(r.skills()).isEmpty();
        assertThat(r.warnings()).hasSize(1);
    }

    @Test
    void defaultRoots() {
        var roots = SkillScanner.defaultRoots(Path.of("/p"), Path.of("/h"));
        assertThat(roots).contains(Path.of("/p/.opencode/skill"), Path.of("/p/.opencode/skills"), Path.of("/p/.claude/skills"),
                Path.of("/h/.config/opencode/skill"), Path.of("/h/.config/opencode/skills"), Path.of("/h/.claude/skills"));
        assertThat(roots.get(0)).isEqualTo(Path.of("/p/.opencode/skill"));
    }
}
