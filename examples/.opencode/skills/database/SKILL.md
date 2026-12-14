---
name: database
description: Read-only SQL queries against the project's databases through JDBC. Use to list tables, describe a table, or run a SELECT.
---

# Database

Run every command with the bash tool, from the project folder (the folder that has `db.properties`).

Profile names are the prefixes in `db.properties`: `demo.url` means profile `demo`. To use the default profile, leave out `--profile`.

1. List tables and views:
   `java -cp "jdbc/*" .opencode/skills/database/Query.java --profile demo --tables`
2. Show the columns of one table:
   `java -cp "jdbc/*" .opencode/skills/database/Query.java --profile demo --describe PEOPLE`
3. Run a query (one SELECT, in double quotes; use single quotes for text values):
   `java -cp "jdbc/*" .opencode/skills/database/Query.java --profile demo "SELECT ID, NAME FROM PEOPLE WHERE ID = 2"`

Rules:
- Only `SELECT` or `WITH ... SELECT`. Never INSERT, UPDATE, DELETE, DROP, or CREATE.
- One statement only. Do not put `;` in the query.
- At most 100 rows are shown. For more, put `--limit N` before the SQL, for example `--limit 500 "SELECT ..."`.
- If the output starts with `error:`, read the message, fix the name or the SQL, and run the command again. Do not change `db.properties` or guess passwords.
- Show the user the table output and say how many rows came back.
