# Sokker Asistente - SQLite web diagnostic

Open the diagnostic page:

`/admin/sqlite-diagnostic`

This endpoint is deliberately independent of application login and `SqlitePersistence`, so it remains usable when SQLite initialization or a migration prevents the application from starting.

## One-time Tomcat configuration

Add a second `Environment` entry alongside the existing `path` entry in Tomcat's `conf/server.xml` (inside the same `Context`):

```xml
<Environment name="sqliteDiagnosticKey" value="REPLACE_WITH_A_LONG_RANDOM_SECRET" type="java.lang.String" override="false" />
```

Use a unique secret of at least 32 random characters. Keep it private and do not commit the real value to the repository. Restart Tomcat after changing `server.xml`.

The page asks for this key and sends it only in an HTTPS POST header. A logged-in administrator can also use the endpoint with the normal admin session. POST requests require a per-session CSRF token in either case.

## Database location and checks

The servlet reads the Tomcat `path` environment entry directly through `SystemUtil.getVar`, just as `ServletContextListener` does, and targets `asistente.db` in that directory. It does not consult `SqlitePersistence` or accept a database path from the browser.

Checks include:
- SQLite engine version.
- Application schema version and identity.
- Relevant player/group tables, indexes, and triggers.
- `PRAGMA quick_check`, `PRAGMA integrity_check`, and `PRAGMA foreign_key_check`.

## Safety and limitations

- The Xerial JDBC connection is read-only and also enables `PRAGMA query_only=ON`.
- No DDL, DML, migrations, repairs, VACUUM, or REINDEX are executed.
- The database is read directly from the configured application data directory; no upload or server-side copy is made.
- If SQLite cannot open the file even in read-only mode, the endpoint reports the open error and does not attempt recovery.
- With WAL journaling, SQLite read-only access may require the existing WAL/SHM sidecar state. Do not delete or alter sidecar files.
- Preserve an untouched backup before any separately authorized repair.

This is a diagnostic endpoint, not a repair tool.
