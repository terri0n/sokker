# Native SQLite persistence migration

## Objective

Make SQLite the only runtime persistence layer. Runtime entities are loaded from and written to typed relational columns. The legacy Properties/CSV formats remain supported only by a one-way importer for existing installations. No runtime code may serialize entities into CSV, store entity payloads in `serialized_data`, or write operational data to external data files.

## Working branch

`feature/sqlite-native-relational-persistence`, based on `feature/sqlite-client-sync-full-migration`.

## Current-state findings (schema version 7)

The current SQLite migration is not yet native relational persistence:

- `team_player` stores `tid,pid,record_type,snapshot_round,serialized_data`. `TeamPlayerDAO` reads and writes CSV strings; its summary query truncates serialized fields in SQL.
- `app_user` stores a serialized `Usuario` payload. `UserDAO` also stores training rows as `user_training.serialized_data`.
- `AsistenteBO` constructs `Jugador` and `Juvenil` from comma-separated strings and calls their `serializar` methods on writes.
- `UsuarioBO` reconstructs `Usuario` from a comma-separated payload and serializes it on save. Training configuration is also stored as comma-separated values.
- `team_player_extension`, `user_property_extension`, and the generic `legacy_properties_entry` preserve arbitrary property keys. These are migration/compatibility mechanisms, not the desired final runtime model.
- `SqlitePropertiesStore` exposes a Properties-compatible database facade. It must be restricted to the legacy import path and removed from normal application persistence.
- FactorX already has a more relational representation in `factorx_player` and `factorx_formation`; its remaining property-extension and import paths need separate review before cleanup.

## Entity inventory discovered

### Jugador

Persistent candidate fields currently declared in the entity include:

`nombre, pid, equipo, tid, edad, valor, jornada, jornada_traspaso, color, demarcacion, condicion, rapidez, tecnica, pases, porteria, defensa, creacion, anotacion, forma, pais, fecha, tarjetas, nt, lesion, en_venta, minutos, demarcacion_entrenamiento, entrenamiento_avanzado, notas, icono, edicion, original, actualizado, talento_min, talento_max, talento, destacar, bot, juvenil, disciplina_tactica, salario, experiencia, trabajo_en_equipo, altura, peso, IMC`.

The current CSV layout is not a flat player row: the first record includes identity/display metadata, followed by a current skill/training block, optionally followed by recursively serialized previous snapshots, and finally unknown trailing fields retained by `campos_extra_serializacion`. The target schema must represent previous snapshots as rows/relations, not nested serialized payloads. Unknown trailing fields are a legacy import concern only; they must be diagnosed during import, not carried into runtime persistence. The final column set must be checked against all constructors, accessors, serialization logic, historical snapshots, and the actual legacy importer before DDL is authored. Transient/session-only fields and derived values must not be persisted merely because they are declared.

### Juvenil

Specific declared fields include:

`nivel, semanas, jugador_campo, nivel_min, nivel_max, m, n`.

Their current CSV layout is much smaller than `Jugador`: name and field-player flag appear only in the first record, followed by round, age, level and weeks. Previous rounds are recursively serialized. Their persistence semantics and relationship to the base player record must be checked against the juvenile serialization and historical code.

### Usuario

Declared fields include account identity and Sokker credentials, team identifiers, current rounds, locale/country, account flags, training-by-round configuration, coach and assistant levels, skill projection factors, display preferences, sum-skill thresholds, scout relationships, notes, and automatic-update credentials.

The existing user CSV includes many optional/versioned sections and uses `*` as a format boundary. Training maps are currently separately stored as another comma-separated payload per round, with formation variants and a serialized coach. They must become normalized child rows. Scout membership is currently stored through the generic `NTDB` properties document and must be mapped to a relational relationship. Sensitive credentials need an explicit storage decision; automatic-update plaintext must not be carried forward by default.

## Target model (to be finalized from source semantics)

- `app_user`: one row per account, typed columns for identity, credentials, team selection, locale, flags, notes and preferences.
- `user_training`: one row per user and round, with typed training/formation fields.
- `user_training_coach`: coach reference and related training levels by user and round, if the source model requires separate relations.
- `team_player`: one current player row per team/player, typed columns for all persisted player attributes.
- `player_history`: typed snapshot rows keyed by team, player and round/edition, including original-player/transfer semantics.
- `team_junior` and `junior_history`: typed junior-specific attributes, with a defined FK to the relevant player snapshot/current player.
- Player group tables remain relational and should reference the canonical player identity.
- FactorX tables remain relational; any duplicated player attributes should be reviewed for whether they are snapshots or derived display data.
- Any remaining operational property documents must be mapped to explicit typed tables/columns before the generic Properties store is retired.

Names and exact columns are provisional until the full field and behavior audit is complete.

## Implementation sequence and gates

1. Complete the field/behavior inventory. Trace every read/write call site, including Asistente, juveniles, histories, FactorX, account/scout flows, backup, admin and migration endpoints.
2. Specify the final schema and data mapping, including nullability, keys, indexes, ownership and snapshot semantics.
3. Implement versioned schema migration and relational DAOs. Do not remove old columns until the importer and new DAO path are both verified.
4. Implement entity-to-row mapping and switch all runtime reads/writes in one coherent cutover. No dual-write mode.
5. Implement one-way legacy Properties/CSV import into the relational schema. Import must be transactional/idempotent and report malformed records with source path and key/PID.
6. Validate migration using production copies: row counts, key sets, references, nulls, representative full-row comparisons, historical chains, user settings and round-trip through entity/DAO.
7. Remove runtime serialization, legacy Properties facade, serialized payload columns/tables and obsolete file-writing paths.
8. Run Java/JSP/Android builds and targeted persistence/API/UI regression tests. Do not merge to main until data-integrity and behavior gates pass.

## Non-negotiable validation

- No lossy conversion of current production data.
- No runtime `serializar()`, CSV `split()`, or serialized entity columns for persistence.
- Legacy parsing is isolated to the importer.
- Summary player reads select only fields needed by the table; training/history remain lazy.
- All multi-table writes are transactional.
- Migration can be safely re-run or detects completion without duplicating records.
- Original production files are not deleted as part of import; retirement is an explicit operational step after verification.

## Detailed serialization audit (source inspection)

This pass inspected the actual entity constructors/serializers and the schema/DAO implementation, rather than inferring the model from the earlier summary.

### Player CSV contract

Jugador.serializar(true) writes first-row metadata in this order:

`nombre,tid,demarcacion,pais,fecha,actualizado,tarjetas,nt,lesion,en_venta,notas,salario,altura,peso,IMC,talento,destacar,color,usuario2,bot`.

Each snapshot then writes:

`jornada,edad,valor,condicion,rapidez,tecnica,pases,porteria,defensa,creacion,anotacion,lesion,forma,demarcacion_entrenamiento,minutos,experiencia,disciplina_tactica,trabajo_en_equipo`.

`entrenamiento_avanzado` is appended only from `JORNADA_NUEVO_ENTRENO`. Historical snapshots are recursively appended. The terminal `*` is part of the legacy format. The summary constructor deliberately skips training position/minutes and limits previous snapshots; the relational DAO must preserve this read-performance behavior without parsing a string.

Important semantic distinctions:
- `usuario` and `usuario2` are object references/session context, not both simple player columns. Transfer ownership history must be modelled explicitly only where behavior requires it.
- `original` is a historical snapshot chain, not a scalar attribute.
- `campos_extra_serializacion` preserves unknown legacy tail fields; it belongs in import diagnostics and must not silently become runtime extension storage.
- `puntos`, `total_entrenamientos2`, `login_duenyo` and other derived/transient runtime state must not be blindly persisted.
- `equipo`, `jornada_traspaso`, `icono`, `edicion`, `talento_min/max`, and `juvenil` do not appear in the current serializer's fixed field sequence. Their source of truth and persistence lifecycle must be traced before deciding columns.

### Junior CSV contract

`Juvenil.serializar(true)` writes `nombre,jugador_campo` once, then each snapshot stores `jornada,edad,nivel,semanas`. Previous snapshots are recursive. `nivel_min,nivel_max,m,n` are declared model fields but are not emitted by this serializer; determine whether they are computed, imported elsewhere, or genuinely persisted before adding columns.

### User CSV contract

`Usuario.serializar()` writes a fixed ordered set of account/configuration values and ends with `*`. The current source includes login/password/Sokker login, team IDs/names, round numbers, failed attempts, NTDB flags, locale/country, display flags, projection factors, per-position skill sum thresholds, player display preferences, an obsolete plaintext-password slot, age-speed factor, and a Base64-encoded automatic-update credential. This is a versioned positional format; the importer must parse by the exact legacy constructor rules, not by a newly invented mapping.

Training is not fully represented in the main user payload. `UsuarioBO` persists one row per round with legacy values for the four training formations, demarcation (old format), coach skills, assistant level and junior level. It currently unions round keys from all four formation maps; the normalized representation must not lose a round merely because formation 0 is empty.

### Current schema/DAO blockers

- `team_player.serialized_data` is `NOT NULL`; `TeamPlayerDAO.save/load/loadSummary` operate exclusively on CSV strings. `loadSummary` uses a recursive SQL CTE to cut the serialized payload to 78 fields. Replace this with a typed projection query, not a string-parsing equivalent.
- `app_user.serialized_data` is nullable, but `UserDAO` treats it as the account payload. `user_training.serialized_data` is `NOT NULL`.
- `UsuarioBO.leer_usuario` still splits both user and training CSV strings; `preparar_guardado` still calls `Usuario.serializar()` and preserves unknown trailing fields by positional merge.
- `SqliteDatabase` is schema version 7. Existing `team_player_extension` and `user_property_extension` are separate from the serialized entity payload; their import/usage semantics must be traced before removal.
- `player_group_assignment` keys player assignment by `(tid,pid)` and enforces user ownership with triggers. A new canonical player identity must preserve default/shared groups and per-user groups without weakening those constraints.

### Next implementation boundary

Do not add a partially normalized v8 schema while the current runtime still reads/writes the v7 CSV columns. First finish the call-site audit for all player/user fields absent from the serializers, identify all remaining Properties-backed operational data, then implement the new schema and DAO cutover as a coordinated change. This branch remains documentation/audit-only at this point.
## Runtime call-site audit

### Asistente player/junior paths

`AsistenteBO` is the central cutover point. The inspected paths currently:
- Load full players and juniors by splitting `TeamPlayerDAO` payloads and invoking the legacy list constructors.
- Load the main-page summary through `TeamPlayerDAO.loadSummary`, then parse the truncated CSV into summary `Jugador` instances.
- Load individual player history by splitting the payload and invoking the full constructor.
- Save current and historical players/juniors by calling `serializar(true)` and passing maps of strings to `TeamPlayerDAO`.
- In the atomic Sokker update path, load the expected pre-update datasets, parse all four collections, apply updates, serialize all four collections again, and commit them with `AsistenteUpdateDAO` in one transaction.
- Load individual juniors by splitting the stored string.

The update transaction is an important invariant: replacing the DAO must keep current players, player history, current juniors, junior history, and user state atomic. A typed DAO must expose transaction-scoped methods so this remains one commit.

### Importer and Properties-backed documents

`LegacyPropertiesImporter` currently parses legacy files into `legacy_properties_entry`; it also contains a separate player-file path that splits property values into fields and feeds `TeamPlayerDAO`. This is the natural one-way import boundary, but it must be extended to populate typed rows directly rather than writing CSV into the runtime DAO.

`SqlitePropertiesStore` is not merely a read-only import adapter: it has public load/save/delete/list operations over generic key/value rows. All callers must be enumerated before restricting it. `FactorxDAO.migrateLegacy` consumes this facade to migrate FactorX documents, and `FactorxDAO` preserves unknown keys in `factorx_property_extension`; FactorX's relational player rows already provide a partial typed mapping. The extension table must be reconciled with a finite, documented allowlist of still-supported operational keys before deletion.

`AsistenteBO` also accesses filesystem paths for attachments and legacy file-oriented administration. Those paths must be classified individually: uploaded attachments or temporary exports are not necessarily application persistence and should not be removed merely because the main data store moves to SQLite.

### Atomic update boundary

`AsistenteUpdateDAO.save` coordinates `TeamPlayerDAO` and `UserDAO` through a shared JDBC connection/transaction. The replacement design must retain this transaction boundary and must not introduce independent DAO commits for each entity family.

### Implementation consequences

- Implement entity mapping at the persistence boundary (for example `PlayerRow`/`PlayerSnapshotRow`, `JuniorRow`, `UserRow`, and typed training rows) rather than continuing to pass `Map<Integer,String>` between BO and DAO layers.
- Keep summary reads as explicit SQL projections over only the columns needed by the player list. Training and older snapshots should remain separately loadable.
- Convert the importer so it parses legacy CSV exactly once, validates all rows and references, and inserts typed rows in one transaction per source dataset. Preserve the original source files until independent verification succeeds.
- Preserve atomic team/user updates by changing `AsistenteUpdateDAO` and all participant DAOs together.