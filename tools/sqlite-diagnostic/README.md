# Sokker Asistente - SQLite read-only diagnostic

This standalone utility diagnoses an Asistente SQLite database without starting
the web application or running its migrations.

## What it checks

- SQLite engine version and internal schema/user versions.
- Application schema metadata, when those tables exist.
- Relevant tables, indexes, and triggers for player/group migrations.
- `PRAGMA quick_check`.
- `PRAGMA integrity_check`.
- `PRAGMA foreign_key_check`.

The connection is opened in SQLite read-only mode and then sets
`PRAGMA query_only=ON`. It executes no DDL, DML, migration, repair, VACUUM,
or REINDEX commands. It checks that the database file exists before opening
it, so a typo cannot create an empty database.

## Requirements

- A JDK (the BAT file compiles the Java source with `javac`).
- Xerial `sqlite-jdbc-3.50.3.0.jar`, matching the version used by the project.

Copy the JDBC JAR next to the BAT file, or pass its full path as the second
argument. The utility does not download a driver.

## Run on Windows

Stop Tomcat first, then run from CMD:

```bat
diagnostico-sqlite.bat "C:\ruta\de\datos\asistente.db"
```

Or provide the driver path explicitly:

```bat
diagnostico-sqlite.bat "C:\ruta\de\datos\asistente.db" "C:\ruta\sqlite-jdbc-3.50.3.0.jar"
```

The report is printed to the console and saved as
`sqlite-diagnostic-YYYYMMDD-HHMMSS.txt` in this directory.

## Safety notes

- Stop Tomcat before running the diagnostic to avoid concurrent activity.
- Do not delete or rename `asistente.db-wal` or `asistente.db-shm`, if present.
- Keep an untouched copy of the original database.
- Do not run SQLite repair commands as part of this diagnosis.
