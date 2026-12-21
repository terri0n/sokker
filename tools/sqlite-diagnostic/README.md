# Sokker Asistente - SQLite web diagnostic

Open the protected diagnostic page after signing in as an application administrator:

`/admin/sqlite-diagnostic`

The servlet resolves the database exactly as the application does:
1. It reads the Tomcat `path` environment entry through `SystemUtil.getVar(SystemUtil.PATH)`.
2. It targets `asistente.db` in that configured directory (or the already configured database file exposed by `SqlitePersistence`).
3. It opens the database with the same Xerial SQLite JDBC driver bundled with the application, using the driver's read-only connection mode.

The browser does not select or upload a database file. It requests the report from the authenticated application server and can display, copy, or download the resulting TXT report.

## Access control

- Requires an authenticated session with the `admin` session attribute, matching the existing administrative database page.
- The report request is POST-only and requires a per-session CSRF token.
- The page and report responses disable caching.
- The endpoint is mapped at `/admin/sqlite-diagnostic`; the JSP is stored under `WEB-INF` and cannot be requested directly.

## Checks

- SQLite engine version (the actual Xerial/JDBC runtime).
- Application schema version and identity.
- Relevant tables, indexes, and triggers for player/group migrations.
- `PRAGMA quick_check`.
- `PRAGMA integrity_check`.
- `PRAGMA foreign_key_check`.

## Safety and limitations

- The JDBC connection is opened in read-only mode and `PRAGMA query_only=ON` is enabled as a second guard.
- No DDL, DML, migrations, repairs, VACUUM, or REINDEX commands are executed.
- The endpoint does not accept a path or filename from the browser; it always uses the configured Asistente database.
- It does not copy, upload, or persist the database or report on the server. The report is returned to the authenticated administrator's browser.
- The database is read while the application server is running. A busy timeout is configured; if another connection prevents a check from completing, the error is included in the report.
- If the database is corrupt enough that SQLite cannot open it read-only, the servlet returns a diagnostic failure; it does not attempt recovery.
- If the database uses WAL journaling, SQLite's read-only support depends on the availability of the required WAL/SHM state. Do not delete or alter sidecar files to make the diagnostic pass.
- Preserve an untouched backup before attempting any separate repair operation.

This is a diagnostic endpoint, not a repair tool.
