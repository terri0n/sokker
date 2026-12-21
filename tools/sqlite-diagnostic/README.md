# Sokker Asistente - SQLite web diagnostic

Open the diagnostic page:

`/admin/sqlite-diagnostic`

This is a temporary, read-only diagnostic endpoint. It does not require application login or any additional Tomcat configuration. Open it only while needed, download the report, and then remove the diagnostic endpoint from the deployment (or deploy the normal application version without it).

## Database location and checks

The servlet reads the existing Tomcat `path` environment entry through `SystemUtil.getVar`, exactly as the application startup listener does, and targets `asistente.db` in that directory. It does not consult `SqlitePersistence`, which may be unavailable after a failed migration, and does not accept a database path from the browser.

Checks include:
- SQLite engine version.
- Application schema version and identity.
- Relevant player/group tables, indexes, and triggers.
- `PRAGMA quick_check`, `PRAGMA integrity_check`, and `PRAGMA foreign_key_check`.

## Safety and limitations

- The endpoint is intentionally available without login so it can be used when SQLite startup failure prevents authentication. Treat the URL as temporary and do not leave this diagnostic build deployed longer than necessary.
- The Xerial JDBC connection is read-only and also enables `PRAGMA query_only=ON`.
- No DDL, DML, migrations, repairs, VACUUM, or REINDEX are executed.
- The database is read directly from the configured application data directory; no upload or server-side copy is made.
- If SQLite cannot open the file even in read-only mode, the endpoint reports the open error and does not attempt recovery.
- With WAL journaling, SQLite read-only access may require the existing WAL/SHM sidecar state. Do not delete or alter sidecar files.
- Preserve an untouched backup before any separately authorized repair.

This is a diagnostic endpoint, not a repair tool.
