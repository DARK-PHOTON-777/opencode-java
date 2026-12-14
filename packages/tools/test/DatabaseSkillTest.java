package opencode.tools;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Runs examples/.opencode/skills/database/Query.java as a subprocess against a file H2 database. */
class DatabaseSkillTest {
    // Paths are relative to the repository root, which is the working directory for the test run.
    static final Path SKILL_DIR = Path.of("examples/.opencode/skills/database");
    static final Path H2_JAR = Path.of("libs/h2-2.3.232.jar");

    @TempDir Path dir;

    record Run(int exit, String out, String err) {}

    @BeforeEach
    void setUp() throws Exception {
        assertThat(H2_JAR).as("H2 jar; run scripts/fetch-deps.sh").exists();
        String url = "jdbc:h2:file:" + dir.resolve("demo").toAbsolutePath();
        try (Connection c = DriverManager.getConnection(url, "sa", "");
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE PEOPLE (ID INT PRIMARY KEY, NAME VARCHAR(40))");
            st.execute("INSERT INTO PEOPLE VALUES (1, 'Ada'), (2, 'Grace'), (3, 'Linus')");
        }
        Properties props = new Properties();
        props.setProperty("demo.url", url);
        props.setProperty("demo.user", "sa");
        props.setProperty("demo.password", "");
        StringWriter text = new StringWriter();
        props.store(text, null);
        Files.writeString(dir.resolve("db.properties"), text.toString());
    }

    Run query(String... args) throws Exception {
        Path out = Files.createTempFile(dir, "out", ".txt");
        Path err = Files.createTempFile(dir, "err", ".txt");
        List<String> cmd = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", H2_JAR.toAbsolutePath().toString(),
                SKILL_DIR.resolve("Query.java").toAbsolutePath().toString(),
                "--config", dir.resolve("db.properties").toString()));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd)
                .directory(dir.toFile())
                .redirectOutput(out.toFile())
                .redirectError(err.toFile())
                .start();
        assertThat(p.waitFor(90, TimeUnit.SECONDS)).as("query finished in time").isTrue();
        return new Run(p.exitValue(), Files.readString(out), Files.readString(err));
    }

    @Test
    void selectPrintsAlignedRows() throws Exception {
        Run r = query("--profile", "demo", "SELECT ID, NAME FROM PEOPLE ORDER BY ID");
        assertThat(r.err()).isEmpty();
        assertThat(r.exit()).isZero();
        assertThat(r.out().lines().toList()).containsExactly(
                "ID  NAME",
                "--  -----",
                "1   Ada",
                "2   Grace",
                "3   Linus",
                "(3 rows)");
    }

    @Test
    void withQueryIsAllowed() throws Exception {
        Run r = query("--profile", "demo", "WITH n AS (SELECT 7 AS V) SELECT V FROM n");
        assertThat(r.exit()).as(r.err()).isZero();
        assertThat(r.out()).contains("7").contains("(1 row)");
    }

    @Test
    void limitStopsAndSaysSo() throws Exception {
        Run r = query("--profile", "demo", "--limit", "2", "SELECT ID FROM PEOPLE ORDER BY ID");
        assertThat(r.exit()).as(r.err()).isZero();
        assertThat(r.out()).contains("(2 rows)").contains("stopped at 2 rows");
    }

    @Test
    void tablesListsTheTable() throws Exception {
        Run r = query("--profile", "demo", "--tables");
        assertThat(r.exit()).as(r.err()).isZero();
        assertThat(r.out()).contains("PEOPLE").contains("TABLE").doesNotContain("INFORMATION_SCHEMA");
    }

    @Test
    void describeFindsLowerCaseName() throws Exception {
        Run r = query("--profile", "demo", "--describe", "people");
        assertThat(r.exit()).as(r.err()).isZero();
        assertThat(r.out()).contains("COLUMN").contains("ID").contains("NAME");
    }

    @Test
    void describeMissingTableFails() throws Exception {
        Run r = query("--profile", "demo", "--describe", "nope");
        assertThat(r.exit()).isEqualTo(1);
        assertThat(r.err()).startsWith("error: ").contains("no table or view named 'nope'");
    }

    @Test
    void writesAreRejectedAndDataIsUntouched() throws Exception {
        List<String> writes = List.of(
                "DELETE FROM PEOPLE",
                "SELECT 1; DROP TABLE PEOPLE",
                "WITH d AS (DELETE FROM PEOPLE RETURNING *) SELECT * FROM d",
                "UPDATE PEOPLE SET NAME = 'x'");
        for (String sql : writes) {
            Run r = query("--profile", "demo", sql);
            assertThat(r.exit()).as(sql).isEqualTo(1);
            assertThat(r.err()).as(sql).startsWith("error: ");
        }
        Run count = query("--profile", "demo", "SELECT COUNT(*) AS N FROM PEOPLE");
        assertThat(count.exit()).as(count.err()).isZero();
        assertThat(count.out()).contains("3");
    }

    @Test
    void keywordsInsideStringLiteralsAreFine() throws Exception {
        Run r = query("--profile", "demo", "SELECT 'DELETE; now' AS S");
        assertThat(r.exit()).as(r.err()).isZero();
        assertThat(r.out()).contains("DELETE; now");
    }

    @Test
    void unknownProfileFailsAndListsProfiles() throws Exception {
        Run r = query("--profile", "nope", "SELECT 1");
        assertThat(r.exit()).isEqualTo(1);
        assertThat(r.err()).contains("no profile 'nope'").contains("demo");
    }

    @Test
    void scannerFindsDatabaseSkill() {
        var result = SkillScanner.scan(List.of(Path.of("examples/.opencode/skills").toAbsolutePath()));
        assertThat(result.warnings()).noneMatch(w -> w.contains("database"));
        var skill = result.skills().stream()
                .filter(s -> s.id().equals("database"))
                .findFirst()
                .orElseThrow();
        assertThat(skill.name()).isEqualTo("database");
        assertThat(skill.description()).isNotBlank();
        assertThat(skill.content()).contains("Query.java");
        assertThat(Path.of(skill.path()).getFileName().toString()).isEqualTo("SKILL.md");
    }
}
