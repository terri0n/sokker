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
