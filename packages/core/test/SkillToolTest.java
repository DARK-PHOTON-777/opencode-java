package opencode.core.tool;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Effect;
import effect4j.Exit;
import java.nio.file.Files;
import java.nio.file.Path;
import opencode.ai.Tool;
import opencode.ai.Tool.ToolCallContext;
import opencode.ai.Tool.ToolFailure;
import opencode.core.Skill;
import opencode.core.SkillScanner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SkillToolTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    @TempDir Path dir;

    private Skill.Registry registry() throws Exception {
        Path d = dir.resolve("effect");
        Files.createDirectories(d.resolve("refs"));
        Files.writeString(d.resolve("SKILL.md"), "---\nname: effect\ndescription: Effect help\n---\n\n# Effect\nUse it.\n");
        Files.writeString(d.resolve("reference.md"), "r");
        Files.writeString(d.resolve("refs/a.md"), "a");
        for (int i = 0; i < 12; i++) Files.writeString(d.resolve("refs/f" + i + ".txt"), "x");
        var reg = new Skill.Registry();
        SkillScanner.registerAll(reg, SkillScanner.scan(java.util.List.of(dir)));
        return reg;
    }

    @Test
    void loadsSkillWithSampledFiles() throws Exception {
        Tool t = SkillTool.tool(registry());
        assertThat(t.name()).isEqualTo("skill");
        String out = Effect.runSync(t.execute().run(JSON.readTree("{\"name\":\"effect\"}"), new ToolCallContext("1", "skill")));
        assertThat(out).startsWith("<skill_content name=\"effect\">\n# Skill: effect\n\n# Effect\nUse it.\n\nBase directory for this skill: "
                + dir.resolve("effect").toAbsolutePath());
        assertThat(out).contains("Note: file list is sampled.").endsWith("</skill_files>\n</skill_content>");
        assertThat(out).doesNotContain("<file>" + dir.resolve("effect/SKILL.md").toAbsolutePath());
        assertThat(out.split("<file>", -1).length - 1).isEqualTo(10);
        assertThat(out).contains("<file>" + dir.resolve("effect/reference.md").toAbsolutePath() + "</file>");
    }

    @SuppressWarnings("unchecked")
    @Test
    void unknownSkillFailsListingAvailable() throws Exception {
        Tool t = SkillTool.tool(registry());
        var ex = Effect.runExit(t.execute().run(JSON.readTree("{\"name\":\"nope\"}"), new ToolCallContext("1", "skill")));
        assertThat(ex).isInstanceOf(Exit.Failure.class);
        String msg = ((ToolFailure) ((Exit.Failure<String, ToolFailure>) ex).error()).message();
        assertThat(msg).contains("nope").contains("Available skills: effect");
    }
}
