# Sokker Asistente - SQLite web diagnostic

Open the browser tool deployed with Sokker Asistente:

`/sqlite-diagnostic.html`

The page lets the user select a local `asistente.db` file, runs the checks in browser memory, and downloads a TXT report. The database is **not uploaded** to the application server.

## Checks

- SQLite engine version.
- Application schema metadata, when present.
- Relevant tables, indexes, and triggers for player/group migrations.
- `PRAGMA quick_check`.
- `PRAGMA integrity_check`.
- `PRAGMA foreign_key_check`.

The database is loaded into an in-memory SQLite instance in the browser and `PRAGMA query_only=ON` is enabled. The page runs no DDL, DML, migrations, repairs, VACUUM, or REINDEX commands. It does not write to the selected file.

## Important limitations

- Stop Tomcat cleanly before making the copy.
- This browser tool reads the selected main database file only. It does not load a companion `-wal` file. If `asistente.db-wal` exists and is non-empty, do not rely on the report as a complete view of the latest committed database state; preserve both files and request a JDBC/server-side diagnostic instead.
- Keep an untouched copy of the original database.
- The SQLite WebAssembly engine is loaded from cdnjs, so the browser needs Internet access.
- The file is read fully into browser memory; very large databases may exceed available memory.
- The SQLite engine version used by sql.js may differ from the Xerial JDBC version bundled with the application. This tool is a first-line diagnostic, not a replacement for reproducing a JDBC-specific error.

## Privacy

The selected file is processed locally by the browser. It is not posted to Sokker Asistente or stored by the page.