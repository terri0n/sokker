# Working Rules and Safety

These rules are mandatory for all work performed on Sokker Asistente (SA).

## Project documentation

All project documentation is stored in the `docs/` directory. This document is the entry point: it contains the working rules, the documentation index, and a quick code map. There is no separate index file.

Before modifying a subsystem:

1. Read the specialized document identified in the index below.
2. Compare the documentation with the current code on the active branch.
3. Remember that documentation is a guide; it does not replace code inspection or verification against the actual database.

### Documents

- [Safe Tomcat deployment](TOMCAT_DEPLOYMENT.md): WAR validation, atomic replacement, and HTTP connector troubleshooting.
- [Database model and inventory](DATABASE.md): known production tables, relational model, and SQLite persistence.
- [Architecture and code map](ARCHITECTURE.md): entities, business logic, Sokker integration, JSPs, and tests.
- [Assistant — functional guide](ASISTENTE.md): features of the main page and its related sections.
- [SETE — functional guide](SETE.md): tactics editor, login, editing, mixing, and saving.
- [Factor X — functional guide](FACTOR_X.md): rankings, editing, history, and administration.
- [Native SQLite persistence](sqlite-native-persistence.md): persistence and SQLite backup contract, behavior, and limitations.

The functional guides describe what each feature does, its business rules, and why non-obvious behavior exists. They should not duplicate implementation details that can be inspected in the code. They must be written in English.

When a responsibility, business rule, or design decision changes, update the relevant specialized document. If a document is added, removed, or reorganized, update this section as well.

## Repository language policy

Sokker Asistente is an **open-source application**. Its repository must be understandable and maintainable by contributors and users worldwide.

**English is the required language for all repository content**, regardless of the language used in conversations with the maintainer. The maintainer may communicate in Spanish (or any other language), but all new or modified repository content must be in English. This includes, among other things:

- Source-code comments, documentation, README files, and technical notes.
- Hardcoded user-facing messages, alerts, validation messages, and error messages.
- Log messages, diagnostic output, test and harness messages, and assertion descriptions.
- Commit messages, branch names, pull request titles, and pull request descriptions.

Do not add Spanish text to source code or documentation just because a task was discussed in Spanish. Translate the intended meaning into clear, natural English.

**Localization exception:** user-interface text that is intentionally translated for end users belongs in the existing internationalization/resource files (for example, `ApplicationResources_*.properties`). Those resources may and should contain their respective target languages. Do not replace localized resource values with English merely to satisfy the repository language policy. New hardcoded UI text should generally be avoided when the application’s localization mechanism is appropriate; if a literal message is genuinely required, it must be in English.

## Quick code map

### Persistence and database

- DDL and initialization: `sokker/src/com/formulamanager/sokker/persistence/SqliteDatabase.java`.
- SQLite configuration and activation: `.../persistence/SqlitePersistence.java` (without initial imports).
- Player identity and duplicate cleanup: `.../persistence/TeamPlayerIdentityMigration.java` (in-place migration, no copy).
- Premature age correction for matchday 1221: `.../persistence/TeamPlayerAgeRepair.java`.
- Player groups by team: explicit versioned migrations in `.../persistence/PlayerGroupTeamMigration.java` (v4 → v5), `.../persistence/PlayerGroupAssignmentMigration.java` (v5 → v6), `.../persistence/AssistantGroupSchemaMigration.java` (v6 → v7), and `.../persistence/PlayerGroupSumskillsMigration.java` (v7 → v8). They do not run during normal startup: `SqlitePersistence.configure()` only accepts and activates schema v8; upgrades are reserved for `SqlitePersistence.initialize()`.
- Compressed SQLite backups sent in streaming chunks: `.../persistence/SqliteBackupService.java` and `.../bo/AsistenteBO.java`; contract and limitations are documented in `sqlite-native-persistence.md`.
- Players, juniors, and history: `.../persistence/TeamPlayerDAO.java`, `TeamPlayerRecord.java`.
- Atomic team update: `.../persistence/AsistenteUpdateDAO.java`.
- Users/accounts: `.../persistence/UserDAO.java`, `UserAccountCodec.java`.
- Training: `.../persistence/UserTrainingRoundCodec.java`; historical trainer-level correction, executed once per account: `.../persistence/TrainerHistoryRepair.java`.
- Scouts: `.../persistence/UserScoutDAO.java`.
- Factor X: `.../persistence/FactorxDAO.java`.

### Domain and business logic

- Player: `sokker/src/com/formulamanager/sokker/entity/Jugador.java`.
- User: `.../entity/Usuario.java`.
- Main coordinator: `.../bo/AsistenteBO.java`.
- Players: `.../bo/JugadorBO.java`.
- Users: `.../bo/UsuarioBO.java`.
- Team: `.../bo/EquipoBO.java`.

### Sokker integration

- HTTP/API: `sokker/src/com/formulamanager/sokker/auxiliares/SokkerApiHttp.java`.
- Navigation/session/compatibility: `.../auxiliares/Navegador.java`.
- Official API contract: https://sokker.org/api/doc

### Web

- Main servlet: `sokker/src/com/formulamanager/sokker/servlets/Servlet.java`.
- Database administration: `.../servlets/AdminDatabaseServlet.java`.
- Read-only SQLite diagnostics (administrators only): `.../servlets/SqliteDiagnosticServlet.java`, URL `/admin/sqlite-diagnostic`.
- Actions: `sokker/src/com/formulamanager/sokker/acciones/`.
- JSPs: `sokker/WebContent/jsp/`.

### Languages and tests

- Resources: `sokker/src/com/formulamanager/sokker/idiomas/ApplicationResources_*.properties`.
- Harnesses: `.github/harness/`.
- Android: `android/SokkerAsistente/`.

## Prior authorization for database changes

**Never modify a database without first consulting the user and obtaining their explicit authorization for the specific change.**

This rule applies to production and development databases whenever an operation can change their schema or data. It includes, but is not limited to:

- DDL: `CREATE`, `ALTER`, `DROP`, `TRUNCATE`.
- Creating, deleting, or modifying tables, columns, indexes, keys, constraints, and triggers.
- Running migrations, upgrade scripts, or schema repairs.
- Automatic schema changes during application startup.
- DML operations that insert, update, or delete existing data, especially in production.
- Tools, harnesses, or utilities that could accidentally target a real database.

Before proposing or executing such an operation:

1. Inspect the affected schema and code flow.
2. Explain to the user what would change, in which tables/objects, and why.
3. Explain the risks, impact, compatibility, and rollback/backup strategy.
4. Wait for explicit authorization for that specific operation.

**Do not interpret “continue”, a generic request to fix an error, or permission to modify code as authorization to change a database.** Without authorization, limit work to analysis, documentation, or code changes that do not execute the prohibited operation. If even a code change could automatically modify an existing database, stop and ask first.

A successful compilation or harness run does not prove that a database change is safe.

## Persistence rules

- Data integrity takes priority over code cleanliness.
- Before modifying persistence, inspect the known real schema, queries, foreign keys, transactions, and dependent classes.
- Do not discard unknown keys or properties when loading and saving data.
- For serialization/import changes, verify round-trip behavior where applicable.
- Do not rewrite closed matchday snapshots during normal updates.
- Do not run historical data repairs without explicit authorization.

## Critical entities

- `Jugador` and `Usuario` require special care; preserve all their data and extensions.
- Players and juniors are independent identities. When a junior is promoted to the first team, they receive a new PID.
- Sokker Asistente positions must not be confused with Sokker training positions.

## Development workflow

1. Inspect the current code and its dependencies first.
2. Read the specialized documentation described in the “Project documentation” section.
3. Compare the documentation with the code and the confirmed production inventory; do not assume the initializer DDL exactly describes production.
4. Make the smallest changes related to the task.
5. Verify behavior, persistence, compatibility, and regressions; do not consider a change complete just because it compiles.
6. Update documentation when a responsibility, flow, or design decision changes.

## Git

- **Default working branch: `feature/sqlite-client-sync-full-migration`.** All development tasks must start and continue on this branch unless the user explicitly specifies another.
- Do not work on `main`, switch branches, or merge branches unless explicitly instructed by the user.
- Do not run CI for design changes.
