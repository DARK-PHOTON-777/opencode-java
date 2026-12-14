# Examples

The `.opencode/` folder here is a sample project for the agent. This page covers the **database** skill, which queries a database through JDBC using only Java 21.

## What it does

`.opencode/skills/database/Query.java` is a single-file Java program. It lists tables, describes a table, or runs one read-only SELECT. It needs only the JDK and the JDBC driver jar for your database.

Safety measures in the tool:
- The connection is set read-only, autocommit is off, and every run ends with a rollback.
- Only one `SELECT` or `WITH ... SELECT` statement is accepted. Statements with `;` or with write keywords (INSERT, UPDATE, DELETE, DROP, ...) are rejected before connecting.
- Queries stop after 30 seconds. Output is capped at 100 rows (`--limit N` to change it).

**The database account should itself be read-only.** The checks above are a guard rail, not the security boundary. Create the account with only `SELECT` rights (or a read-only role) so that a bug or a bad prompt cannot change data.

## Setup

1. Put the JDBC driver jar (or several jars) in a `jdbc/` folder inside the project folder. Any JDBC driver works. Pick one that is pure Java: drivers that ship native libraries (for example some SQLite drivers) are not allowed on the target PC.
   - H2 (pure Java, handy for testing): `com.h2database:h2`
   - PostgreSQL: `org.postgresql:postgresql`
   - MySQL / MariaDB: `com.mysql:mysql-connector-j` or `org.mariadb.jdbc:mariadb-java-client`
   - Other databases: their official JDBC jar.
2. Copy `examples/db.properties.example` to `db.properties` in the project folder and edit it. Each profile is a prefix: `prod.url`, `prod.user`, `prod.password`.
   - Put the password in an environment variable and write `prod.password=env:PROD_DB_PASSWORD`, so it is not stored in the file.
   - Add `db.properties` to `.gitignore` so it is not committed.
3. Make sure `java` (JDK 21 or later) is on the PATH.
4. Copy the `examples/.opencode` folder into the project folder, or point the agent at it.

## Commands

Run these from the project folder. The `jdbc/*` wildcard puts every jar in `jdbc/` on the class path.

Linux:

```sh
export PROD_DB_PASSWORD='the-password'     # only if the profile uses env:

java -cp "jdbc/*" .opencode/skills/database/Query.java --profile prod --tables
java -cp "jdbc/*" .opencode/skills/database/Query.java --profile prod --describe orders
java -cp "jdbc/*" .opencode/skills/database/Query.java --profile prod --limit 500 "SELECT id, total FROM orders WHERE total > 100"
```

Windows (PowerShell):

```powershell
$env:PROD_DB_PASSWORD = 'the-password'     # only if the profile uses env:

java -cp "jdbc\*" .opencode\skills\database\Query.java --profile prod --tables
java -cp "jdbc\*" .opencode\skills\database\Query.java --profile prod --describe orders
java -cp "jdbc\*" .opencode\skills\database\Query.java --profile prod --limit 500 "SELECT id, total FROM orders WHERE total > 100"
```

Windows (cmd): set the variable with `set PROD_DB_PASSWORD=the-password`, then use the same `java -cp "jdbc\*" ...` commands as above.

Other options:
- `--config FILE` reads connection profiles from another file instead of `db.properties`.
- Without `--profile`, the profile named `default` is used.
- Exit code is 0 on success, 1 on a failed query or connection, and 2 for a bad command line.

## Troubleshooting

- `No suitable driver found`: the driver jar is missing from `jdbc/`, or the URL prefix does not match the driver.
- `environment variable ... is not set`: set the variable in the same shell before running the command.
- `no profile 'x'`: the error lists the profiles that exist in the file.
- Windows paths in `db.properties` need escaped backslashes (`C:\\data\\app`), or use forward slashes (`C:/data/app`).
