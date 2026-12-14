// Read-only JDBC query tool for the "database" example skill.
//
// Run from the project folder (JDK 21+, no other dependencies):
//   java -cp "jdbc/*" .opencode/skills/database/Query.java [--config FILE] [--profile NAME] [--limit N] "SELECT ..."
//   java -cp "jdbc/*" .opencode/skills/database/Query.java [--config FILE] [--profile NAME] --tables
//   java -cp "jdbc/*" .opencode/skills/database/Query.java [--config FILE] [--profile NAME] --describe TABLE

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Query {
    static final int DEFAULT_LIMIT = 100;
    static final int MAX_LIMIT = 10_000;
    static final int QUERY_TIMEOUT_SECONDS = 30;
    static final int MAX_CELL_WIDTH = 60;
    static final String DEFAULT_PROFILE = "default";
    static final String USAGE = """
            usage:
              java -cp "jdbc/*" .opencode/skills/database/Query.java [--config FILE] [--profile NAME] [--limit N] "SELECT ..."
              java -cp "jdbc/*" .opencode/skills/database/Query.java [--config FILE] [--profile NAME] --tables
              java -cp "jdbc/*" .opencode/skills/database/Query.java [--config FILE] [--profile NAME] --describe TABLE
            """;

    /** An expected failure, reported to the user as "error: ..." with exit code 1. */
    static final class Fail extends RuntimeException {
        Fail(String message) {
            super(message);
        }
    }

    /** A bad command line, reported with the usage text and exit code 2. */
    static final class Usage extends RuntimeException {
        Usage(String message) {
            super(message);
        }
    }

    /** Catalog schemas hidden from --tables. */
    static final List<String> SYSTEM_SCHEMAS = List.of(
            "INFORMATION_SCHEMA", "PG_CATALOG", "SYS", "SYSTEM", "MYSQL", "PERFORMANCE_SCHEMA");

    record Profile(String url, String user, String password) {}

    record Table(List<String> headers, List<List<String>> rows, String note) {}

    static final class Options {
        Path config = Path.of("db.properties");
        String profile = DEFAULT_PROFILE;
        int limit = DEFAULT_LIMIT;
        boolean help;
        boolean tables;
        String describe;
        String sql;
    }

    // Comments and string literals, matched left to right so a '--' inside a literal is not a comment.
    static final Pattern LEXICAL = Pattern.compile("('(?:[^']|'')*')|(--[^\\n]*)|(/\\*.*?\\*/)", Pattern.DOTALL);
    static final Pattern STRING_LITERAL = Pattern.compile("'(?:[^']|'')*'");
    static final Pattern STARTS_READ = Pattern.compile("^(SELECT|WITH)\\b", Pattern.CASE_INSENSITIVE);
    static final Pattern WRITE_WORD = Pattern.compile(
            "\\b(INSERT|UPDATE|DELETE|MERGE|UPSERT|DROP|ALTER|CREATE|TRUNCATE|GRANT|REVOKE|EXEC|EXECUTE|CALL|COPY|INTO|ATTACH|DETACH|PRAGMA|VACUUM)\\b",
            Pattern.CASE_INSENSITIVE);

    public static void main(String[] args) {
        int code = 0;
        try {
            Options o = parse(args);
            if (o.help) {
                System.out.print(USAGE);
            } else {
                print(System.out, run(o));
            }
        } catch (Usage e) {
            System.err.println("error: " + e.getMessage());
            System.err.print(USAGE);
            code = 2;
        } catch (Fail | IOException e) {
            System.err.println("error: " + e.getMessage());
            code = 1;
        } catch (SQLException e) {
            String m = e.getMessage() == null ? e.toString() : e.getMessage().strip();
            if (m.startsWith("No suitable driver")) {
                m += " (put the JDBC driver jar in jdbc/ and keep -cp \"jdbc/*\")";
            }
            System.err.println("error: database: " + m);
            code = 1;
        }
        System.out.flush();
        System.exit(code);
    }

    static Options parse(String[] args) {
        Options o = new Options();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            switch (a) {
                case "-h", "--help" -> o.help = true;
                case "--config" -> o.config = Path.of(valueOf(args, ++i, a));
                case "--profile" -> o.profile = valueOf(args, ++i, a);
                case "--limit" -> o.limit = limitOf(valueOf(args, ++i, a));
                case "--tables" -> o.tables = true;
                case "--describe" -> o.describe = valueOf(args, ++i, a);
                default -> {
                    if (a.startsWith("--")) throw new Usage("unknown option " + a);
                    if (o.sql != null) throw new Usage("pass one SQL statement, in double quotes");
                    o.sql = a;
                }
            }
        }
        if (o.help) return o;
        int modes = (o.sql != null ? 1 : 0) + (o.tables ? 1 : 0) + (o.describe != null ? 1 : 0);
        if (modes != 1) throw new Usage("give exactly one of: an SQL statement, --tables, --describe TABLE");
        if (o.profile.isBlank()) throw new Usage("--profile is empty");
        return o;
    }

    static String valueOf(String[] args, int i, String option) {
        if (i >= args.length) throw new Usage("missing value for " + option);
        return args[i];
    }

    static int limitOf(String text) {
        int n;
        try {
            n = Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            throw new Usage("--limit must be a whole number, got '" + text + "'");
        }
        if (n < 1 || n > MAX_LIMIT) throw new Usage("--limit must be between 1 and " + MAX_LIMIT);
        return n;
    }

    static Table run(Options o) throws IOException, SQLException {
        String sql = o.sql == null ? null : checkReadOnly(o.sql);
        Profile p = loadProfile(o.config, o.profile);
        try (Connection c = open(p)) {
            try {
                if (sql != null) return query(c, sql, o.limit);
                if (o.tables) return tables(c);
                return describe(c, o.describe);
            } finally {
                try {
                    c.rollback();
                } catch (SQLException ignored) {
                    // Read-only session: nothing to undo, and the close below ends it anyway.
                }
            }
        }
    }

    /** Accepts exactly one SELECT (or WITH ... SELECT) statement and returns it without comments or a trailing ';'. */
    static String checkReadOnly(String input) {
        Matcher m = LEXICAL.matcher(input);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            // Keep string literals as they are; replace comments with a space.
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) != null ? m.group(1) : " "));
        }
        m.appendTail(sb);
        String sql = sb.toString().strip();
        while (sql.endsWith(";")) sql = sql.substring(0, sql.length() - 1).strip();
        if (sql.isEmpty()) throw new Fail("empty SQL statement");
        // Look at the statement with string literals blanked out, so text like 'a;b' or 'DELETE' is harmless.
        String bare = STRING_LITERAL.matcher(sql).replaceAll("''");
        if (bare.indexOf(';') >= 0) throw new Fail("only one statement is allowed; remove the ';' between statements");
        if (!STARTS_READ.matcher(bare).find()) throw new Fail("only SELECT or WITH ... SELECT queries are allowed");
        Matcher w = WRITE_WORD.matcher(bare);
        if (w.find()) throw new Fail("'" + w.group(1).toUpperCase(Locale.ROOT) + "' is not allowed; this tool is read-only");
        return sql;
    }

    static Profile loadProfile(Path file, String name) throws IOException {
        if (!Files.isRegularFile(file)) {
            throw new Fail("config file not found: " + file
                    + " (copy db.properties.example to db.properties, or pass --config FILE)");
        }
        Properties props = new Properties();
        try (var in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            props.load(in);
        }
        String url = props.getProperty(name + ".url");
        if (url == null || url.isBlank()) {
            TreeSet<String> names = profiles(props);
            throw new Fail("no profile '" + name + "' in " + file + " (profiles: "
                    + (names.isEmpty() ? "none" : String.join(", ", names)) + ")");
        }
        String user = props.getProperty(name + ".user", "").trim();
        String password = props.getProperty(name + ".password", "");
        if (password.startsWith("env:")) {
            String variable = password.substring(4).trim();
            password = System.getenv(variable);
            if (password == null) {
                throw new Fail("environment variable " + variable + " (password of profile '" + name + "') is not set");
            }
        }
        return new Profile(url.trim(), user, password);
    }

    static TreeSet<String> profiles(Properties props) {
        TreeSet<String> names = new TreeSet<>();
        for (String key : props.stringPropertyNames()) {
            if (key.endsWith(".url")) names.add(key.substring(0, key.length() - ".url".length()));
        }
        return names;
    }

    static Connection open(Profile p) throws SQLException {
        Properties props = new Properties();
        if (!p.user().isEmpty()) props.setProperty("user", p.user());
        props.setProperty("password", p.password());
        Connection c = DriverManager.getConnection(p.url(), props);
        try {
            c.setAutoCommit(false);
            c.setReadOnly(true);
        } catch (SQLException e) {
            c.close();
            throw e;
        }
        return c;
    }

    static Table query(Connection c, String sql, int limit) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
            try (ResultSet rs = st.executeQuery(sql)) {
                ResultSetMetaData md = rs.getMetaData();
                int cols = md.getColumnCount();
                List<String> headers = new ArrayList<>();
                for (int i = 1; i <= cols; i++) headers.add(md.getColumnLabel(i));
                List<List<String>> rows = new ArrayList<>();
                boolean more = false;
                while (rs.next()) {
                    if (rows.size() == limit) {
                        more = true;
                        break;
                    }
                    List<String> row = new ArrayList<>(cols);
                    for (int i = 1; i <= cols; i++) row.add(cell(rs.getString(i)));
                    rows.add(row);
                }
                String note = more ? "(stopped at " + limit + " rows; use --limit N for more)" : null;
                return new Table(headers, rows, note);
            }
        }
    }

    static Table tables(Connection c) throws SQLException {
        DatabaseMetaData md = c.getMetaData();
        List<List<String>> rows = new ArrayList<>();
        try (ResultSet rs = md.getTables(null, null, "%", new String[] {"TABLE", "VIEW"})) {
            while (rs.next()) {
                String schema = text(rs.getString("TABLE_SCHEM"));
                if (SYSTEM_SCHEMAS.contains(schema.toUpperCase(Locale.ROOT))) continue;
                rows.add(List.of(schema, text(rs.getString("TABLE_NAME")), text(rs.getString("TABLE_TYPE"))));
            }
        }
        rows.sort(Comparator.comparing((List<String> r) -> r.get(0)).thenComparing(r -> r.get(1)));
        return new Table(List.of("SCHEMA", "TABLE", "TYPE"), rows, null);
    }

    static Table describe(Connection c, String name) throws SQLException {
        String schema = null;
        String table = name.strip();
        int dot = table.lastIndexOf('.');
        if (dot > 0) {
            schema = table.substring(0, dot);
            table = table.substring(dot + 1);
        }
        if (table.isEmpty()) throw new Fail("--describe needs a table name");
        DatabaseMetaData md = c.getMetaData();
        // Some databases are case-sensitive about names: try the name as given, then upper and lower case.
        LinkedHashSet<String> candidates = new LinkedHashSet<>(
                List.of(table, table.toUpperCase(Locale.ROOT), table.toLowerCase(Locale.ROOT)));
        for (String candidate : candidates) {
            List<List<String>> rows = new ArrayList<>();
            try (ResultSet rs = md.getColumns(null, schema, candidate, "%")) {
                while (rs.next()) {
                    rows.add(List.of(
                            text(rs.getString("COLUMN_NAME")),
                            text(rs.getString("TYPE_NAME")),
                            text(rs.getString("COLUMN_SIZE")),
                            text(rs.getString("IS_NULLABLE"))));
                }
            }
            if (!rows.isEmpty()) return new Table(List.of("COLUMN", "TYPE", "SIZE", "NULLABLE"), rows, null);
        }
        throw new Fail("no table or view named '" + name + "' (try --tables)");
    }

    static String cell(String value) {
        if (value == null) return "NULL";
        String s = value.replaceAll("\\s", " ");
        return s.length() > MAX_CELL_WIDTH ? s.substring(0, MAX_CELL_WIDTH - 3) + "..." : s;
    }

    static String text(String value) {
        return value == null ? "" : value;
    }

    static void print(PrintStream out, Table t) {
        int n = t.headers().size();
        int[] width = new int[n];
        for (int i = 0; i < n; i++) width[i] = t.headers().get(i).length();
        for (List<String> row : t.rows()) {
            for (int i = 0; i < n; i++) width[i] = Math.max(width[i], row.get(i).length());
        }
        printLine(out, t.headers(), width);
        List<String> rule = new ArrayList<>();
        for (int w : width) rule.add("-".repeat(w));
        printLine(out, rule, width);
        for (List<String> row : t.rows()) printLine(out, row, width);
        int count = t.rows().size();
        out.println("(" + count + (count == 1 ? " row)" : " rows)"));
        if (t.note() != null) out.println(t.note());
    }

    static void printLine(PrintStream out, List<String> cells, int[] width) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cells.size(); i++) {
            String s = cells.get(i);
            if (i < cells.size() - 1) {
                sb.append(s).append(" ".repeat(width[i] - s.length())).append("  ");
            } else {
                sb.append(s);
            }
        }
        out.println(sb);
    }
}
