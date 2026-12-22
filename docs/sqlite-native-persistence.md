# Migración inicial desde .properties: contrato definitivo

> **Documento histórico — importación inicial retirada.** Este documento conserva el diseño y las decisiones de la migración inicial desde ficheros `.properties`, pero ya no describe el runtime actual. Se han eliminado el servlet de migración, el coordinador de importación, los importadores y sus utilidades/harnesses. No se importan ficheros al arrancar. La persistencia operativa es SQLite; `SqlitePropertiesStore` sigue siendo el almacén de documentos genéricos que la aplicación ya utiliza. Para el esquema y el comportamiento vigentes consulta [DATABASE.md](DATABASE.md). La actualización de identidad v2→v3 es in-place, sin copia ni reconstrucción de tablas grandes; la reparación de edad 1221 se ejecuta al arrancar. Los backups se comprimen en streaming y cada fragmento se envía por correo al completarse, sin acumular ZIP en disco. Consulta `SqliteBackupService` y `AsistenteBO.crear_backups()` para el flujo vigente.


Este apartado es la especificación vigente y prevalece sobre las notas históricas de desarrollo que aparecen más abajo.

## Backups SQLite por correo

La tarea programada de los miércoles genera backups independientes de Asistente y Factor X. `SqliteBackupService.createAndConsumeParts()` lee la base en modo consistente, genera un único ZIP lógico y entrega fragmentos de 20 MiB al consumidor de `AsistenteBO`, que envía cada uno por correo inmediatamente. Los bytes de cada fragmento se mantienen en memoria; no se crean archivos temporales ni se acumulan todos los ZIP en el servidor.

Los adjuntos usan nombres con generación y número de fragmento (`.partNNNNof0000`). El total no se conoce al enviar los primeros correos; por eso, al terminar correctamente se envía un correo `BACKUP COMPLETE` con la generación y el número total. Solo debe considerarse válido un conjunto que tenga ese mensaje de finalización. Para reconstruir el ZIP, se concatenan los adjuntos de una misma generación en orden ascendente de fragmento. `SqliteBackupService.restoreParts()` acepta este formato de total desconocido, además del formato histórico `.partNNNNofNNNN`.

El tamaño máximo de cada fragmento es de 20 MiB, igual que el límite que ya se utilizaba en los backups por correo. El backup se verifica con `PRAGMA integrity_check` antes de leerlo; la finalización del ZIP y el commit de la transacción preceden al correo `BACKUP COMPLETE`. Si falla un envío, no se manda el marcador de finalización y el conjunto parcial no debe restaurarse.

**Impacto de concurrencia:** la lectura consistente mantiene abierta la transacción SQLite mientras se generan y envían los fragmentos. Como el modo actual es `DELETE`, los commits de escritura pueden esperar durante esta operación. El streaming elimina el espacio temporal en disco, pero no elimina esa contención; debe vigilarse la duración de los envíos y los tiempos de escritura los miércoles.

## Objetivo y límites

- La fuente de verdad para una instalación nueva son los ficheros `.properties` existentes.
- Crear las bases SQLite directamente con el esquema relacional definitivo. No migrar bases SQLite de desarrollo ni mantener cadenas de actualizaciones entre esquemas.
- Importar cada campo conocido a su columna tipada en la tabla de su dominio. Está prohibido usar una columna con el CSV/serialización completa como almacenamiento operativo o como sustituto de la normalización.
- Los campos desconocidos deben conservarse separadamente como extensiones estructuradas (clave/valor u ordinal/token), vinculadas al documento, entidad y snapshot de origen. No deben desplazar ni sustituir los campos conocidos.
- Los ficheros originales se conservan intactos como respaldo. No se eliminan durante la importación ni como efecto secundario de la activación.
- `iberica.properties` queda excluido.
- La URL de entrada existente se conserva: `/admin/migracion-sqlite` (anotación `@WebServlet` de `MigracionSqliteServlet`). Se modifica el proceso interno; no se crea otra URL ni otro servlet.

## Ciclo de vida de las bases

El arranque normal de Tomcat solo configura las rutas de datos y comprueba si ya existen dos bases migradas que puedan activarse. No crea ficheros SQLite ni inicializa esquemas. La creación de `asistente.db`, `factorx.db` y sus esquemas definitivos pertenece exclusivamente a la operación explícita de `POST /admin/migracion-sqlite`. Un fallo de esa operación debe quedar como `FAILED` y mostrar el mensaje y las causas de la excepción; nunca puede confundirse con una migración completada.

Para la base Asistente, `schema_version=8` junto con el `schema_identity` definitivo constituye el marcador de finalización de la cadena v2→v8. Si ambos coinciden, `SqlitePersistence.configure()` activa la base sin volver a ejecutar las validaciones estructurales y de datos de cada migración anterior. Si falta el marcador, la versión es anterior o la identidad no coincide, se conserva la ruta de comprobación/migración y los errores no se ocultan. Esto evita repetir en cada reinicio consultas de validación sobre las tablas grandes sin convertir un esquema desconocido en uno aceptado.

## Secuencia obligatoria

1. **Inventario y protección**: enumerar los ficheros de ambos dominios, clasificarlos por formato/ruta, detectar colisiones y documentos no reconocidos, calcular hashes y conservar los originales. No marcar como migrado un documento sin clasificar.
2. **Esquema inicial**: crear desde cero `asistente.db` y `factorx.db` con tablas, columnas, claves, índices y relaciones definitivos. No ejecutar migraciones DDL de esquemas de desarrollo.
3. **Usuarios**: interpretar el formato legacy en memoria y guardar los campos conocidos de `Usuario` en columnas de cuenta; jornadas de entrenamiento en filas tipadas por jornada; scouts y preferencias en sus relaciones/tablas. Conservar campos desconocidos y vacíos en extensiones sin perder orden cuando sea semánticamente relevante.
4. **Jugadores**: interpretar la gramática real de `Jugador` (metadatos, bloques opcionales, snapshots recursivos, centinelas y campos extra); guardar identidad/datos propios en `team_player_relational` y cada observación en `team_player_snapshot`, con habilidades, entrenamiento, NTDB e injury en columnas tipadas. Guardar extensiones desconocidas con su PID, tipo de registro, jornada de backup, índice de snapshot y ordinal del token.
5. **Juveniles**: columnas tipadas para identidad, nivel, semanas, campo y jornada; snapshots históricos en filas relacionadas, nunca una cadena recursiva.
6. **Backups e históricos**: conservar separados plantilla actual, histórico de jugadores, juveniles, histórico de juveniles y cada backup numerado mediante `snapshot_round`. Los mismos PID pueden aparecer en varias jornadas sin colisión.
7. **Factor X**: columnas tipadas para jugadores, habilidades, valores originales, jornadas, ediciones y formaciones. Extensiones por documento para campos desconocidos.
8. **Otros datos**: asignaciones de grupos, penalizaciones IP, scouts y demás persistencia activa deben tener importador y destino relacional explícitos. No basta con copiar sus propiedades a una tabla genérica.
9. **Verificación**: en una transacción por documento/dataset, leer desde el archivo, convertir, insertar y reconstruir desde los DAO; comparar campos, nulls, extensiones, claves, relaciones y snapshots. Informar ruta, clave/PID y campo en cualquier discrepancia. No completar el marcador global mientras existan errores o documentos sin clasificar.
10. **Activación**: activar el enrutamiento SQLite únicamente cuando ambos dominios hayan pasado la verificación integral. La operación normal leerá/escribirá solo columnas relacionales.
11. **Retirada del legado operativo**: retirar `SqlitePropertiesStore`, `legacy_properties_entry`, payloads serializados y fallbacks de lectura/escritura cuando todos sus consumidores hayan sido migrados. El parser CSV/Properties permanecerá aislado en el importador unidireccional.
12. **Regresión**: compilar Java/JSP/Android según aplique y ejecutar pruebas de round-trip, backups, transferencia entre clubes, entrenamiento, Factor X, grupos, login y reinicio.

## Condiciones de aceptación

- Cada campo conocido termina en una columna tipada o en una tabla relacional de su dominio.
- Ninguna entidad de Usuario/Jugador/Juvenil/Factor X depende de una columna con su serialización completa para cargarse.
- Campos desconocidos, vacíos y opcionales se conservan con su contexto exacto.
- Importación repetible/idempotente, transaccional y con informe de errores.
- Los originales no se modifican ni eliminan.
- Se reutiliza exactamente `/admin/migracion-sqlite`.
- La migración solo se declara completa tras validar copias representativas y los ficheros reales de producción.

## Estado real de implementación

La rama importa directamente desde los ficheros originales a los DAO tipados de Usuario/entrenamiento, Jugador/Juvenil/snapshots/backups, Factor X, scouts, penalizaciones IP y catálogo de URLs. Los consumidores de `IPs`, `URLs` y `NTDB` ya leen y escriben mediante sus DAOs tipados (`LoginIpPenaltyDAO`, `ApplicationUrlDAO` y `UserScoutDAO`); `NTDB` conserva la interfaz de mapa usada por configuración y borrado de cuentas, pero reconstruye/reemplaza las relaciones normalizadas. Los grupos se resuelven solo desde `team_player_relational` y asignaciones explícitas, sin fallback serializado. Las asignaciones de grupo duplicadas para un mismo TID también se rechazan si proceden de varios ficheros con nombres numéricamente equivalentes. Los importadores tipados leen directamente los ficheros originales y no dependen de `SqlitePropertiesStore`; el almacén genérico queda limitado a documentos auxiliares no clasificados y a la preservación de sus claves. La importación verifica el round-trip de las claves desconocidas y de los catálogos tipados antes de escribir sus marcadores de finalización. Se rechazan inventarios que contengan cuentas cuyos nombres normalizados colisionen, alias Factor X (`_inter` y `_venezuela`) que apunten al mismo conjunto o varios ficheros que representen el mismo TID/tipo/jornada. La única colisión admitida es el fichero principal del equipo junto a `prueba/<tid>.properties`: este último aporta exclusivamente PID 0, se fusiona con la plantilla real, conserva las extensiones y la identidad del documento principal, y nunca sustituye a los jugadores existentes. `SqlitePersistence.forFile` rechaza los ficheros de cuentas y los catálogos tipados para impedir que se cuelen por el almacén genérico. Cada documento directo registra su SHA-256 en `legacy_import_manifest`; antes de activar SQLite se comprueban hashes, clasificación del inventario, `PRAGMA integrity_check`, `PRAGMA foreign_key_check` y la ausencia de la tabla obsoleta `team_player`. Antes de importar se crea en cada raíz un ZIP de respaldo inmutable con inventario, tamaños, fechas y SHA-256; se vuelve a verificar antes de activar y en cada reinicio. El esquema ya no contiene `team_player.serialized_data`; `AsistenteBO`, las actualizaciones atómicas, los resúmenes, la lectura de juveniles, la procedencia de traspasos y la herramienta de reparación trabajan con `TeamPlayerRecord` y snapshots relacionales. No hay backfills perezosos ni doble escritura de jugadores. El borrado de cuentas se serializa con la migración, elimina los registros relacionales y conserva los `.properties` y backups originales. La URL administrativa existente `/admin/migracion-sqlite` se mantiene.

**El corte aún no está listo para producción**: el almacén genérico `SqlitePropertiesStore` se conserva únicamente como soporte de preservación para documentos desconocidos/no clasificados; los consumidores activos conocidos (`URLs`, `IPs`, `NTDB`, cuentas, grupos, jugadores y Factor X) ya tienen rutas tipadas. Falta contrastar este inventario con los ficheros reales de producción para confirmar que no existe otro documento activo sin DAO. También falta ejecutar la importación con el conjunto real de `.properties` de producción y verificar la reconstrucción completa de usuarios, jugadores, juveniles, históricos, backups, Factor X y traspasos. No activar ni fusionar hasta completar esas comprobaciones.

---

# Native SQLite persistence

> **Esquema de instalación: inicial y único.** La versión de producción se crea directamente desde los ficheros `.properties` existentes. No se soportan ni se ejecutan actualizaciones entre esquemas SQLite de desarrollo. Las tablas `schema_version` (`1`) y `schema_identity` (`sokker-native-relational-import-final`) identifican el esquema inicial y rechazan cualquier base de pruebas anterior, incluso si reutiliza el número `1`; no son una cadena de migraciones. Los marcadores `migration_marker` de los importadores son distintos: permiten completar de forma segura la importación inicial de los ficheros `.properties`.

> La SQLite creada durante las pruebas locales es desechable. Si tiene otro esquema, la aplicación la rechazará sin transformarla. La fuente de datos para una instalación nueva son los ficheros `.properties`; no se deben copiar ni actualizar bases SQLite intermedias.

## Estado de implementación

- `SqliteDatabase` crea directamente el esquema relacional definitivo con versión inicial `1`. No contiene migraciones DDL para versiones SQLite anteriores.
- Las tablas de jugadores, snapshots y extensiones incluyen `snapshot_round` desde su creación. La procedencia de traspasos se crea directamente con clave por equipo destino, jugador y jornada de traspaso.
- `app_user` se crea con todas sus columnas definitivas. Las cuentas y rondas de entrenamiento se importan desde los `.properties` a columnas relacionales y extensiones ordenadas; no se convierten tablas `serialized_data` de SQLite antiguo.
- La importación inicial conserva los ficheros originales. Los importadores especializados normalizan usuarios, entrenamiento, jugadores, juveniles, históricos, backups, grupos y Factor X.
- La importación de jugadores verifica los registros tipados mediante lectura posterior y conserva los payloads originales como fuente de recuperación. El funcionamiento normal utiliza los DAO relacionales y no depende de una base SQLite de una versión previa.
- Los marcadores de importación de `.properties` permiten reanudar una importación interrumpida sin convertirlos en migraciones de esquema.

## Invariantes de datos

- `Jugador` y `Usuario` deben conservar todos los campos conocidos, campos desconocidos, valores vacíos y metadatos históricos que aparezcan en los ficheros reales.
- Los backups numerados se identifican por su `snapshot_round`; nunca se mezclan con la plantilla actual.
- Las cuatro colecciones de jugadores/juveniles (actuales e históricas) se actualizan atómicamente.
- Los datos de prueba (`prueba/<tid>.properties`) mantienen separadas la configuración de entrenamiento del usuario de prueba y el jugador PID 0.
- `iberica.properties` está fuera del alcance: no se importa ni se usa como persistencia.

---



## Usuarios de entrenamiento de prueba

Los documentos legacy `prueba/<tid>.properties` contienen dos tipos de datos del mismo ámbito:
- El jugador de prueba, PID 0, que se migra a `team_player`.
- Una configuración de entrenamiento independiente, que se migra a `app_user` con `user_type='TEST'`.

El usuario de prueba no es una cuenta de acceso ni aparece en los listados de cuentas. Es una entidad de entrenamiento vinculada mediante `parent_user_id` a la cuenta principal que la creó. La relación es obligatoria y usa borrado en cascada: al eliminar la cuenta propietaria se elimina su configuración de prueba. Si el equipo es compartido, el PID 0 se elimina por separado sin borrar el resto de los jugadores del equipo.

El importador obtiene la cuenta propietaria comparando el TID del usuario de prueba con el TID de las cuentas principales. Si varias cuentas comparten ese TID, cualquiera es válida como propietaria; el importador elige de forma determinista la primera por login. Solo aborta si no existe ninguna cuenta principal con ese TID. La configuración de entrenamiento y sus propiedades se conservan en las tablas de usuario; no se duplican como extensiones del documento de jugadores.
 
## Objective

Make SQLite the only runtime persistence layer. Runtime entities are loaded from and written to typed relational columns. The legacy Properties/CSV formats remain supported only by a one-way importer for existing installations. No runtime code may serialize entities into CSV, store entity payloads in `serialized_data`, or write operational data to external data files.

## Working branch

`feature/sqlite-native-relational-completion`, based on the transfer-provenance work at `b8ae39a8e3ddf797f721e644f84a58a6ad84dbb7`.

## Historical audit notes (development snapshots only; not a schema-upgrade plan)

> The following audit was accumulated during development and contains superseded snapshots of the implementation. Any mention of schemas 8–18, SQLite upgrades, transitional `user_training`/`serialized_data` tables, or pending player cutover is historical context only. It is not implemented or supported by the current one-shot bootstrap described above.

The user/account domain has now moved to relational runtime persistence, while player and junior persistence remains serialized:

- `team_player` remains the import/fallback store for legacy payloads, including numbered backup files. The normalized `team_player_relational`, `team_player_snapshot`, and `team_player_snapshot_extension` tables include `snapshot_round` in their composite keys, so each backup has independent typed records, snapshots, and unknown-field extensions. The live `actualizar_equipo` path now converts any remaining legacy datasets in memory, checks both typed and legacy pre-update state optimistically, writes all four typed datasets atomically, and removes the four current-round serialized payload sets in the same transaction. `grabar_jugadores` and `grabar_juveniles` also write typed records only and clear their current-round legacy payloads. Runtime full-roster, summary, single-player and former-club reads prefer typed records; if a legacy dataset has not yet been backfilled, the current read path still parses it and lazily creates its typed counterpart. After user records are imported, the migration servlet now normalizes every current and numbered player/junior document across all managed teams, reads the typed rows back for equality verification, and records a dedicated completion marker. The original serialized payloads and source files remain retained as recovery copies; normal runtime reads prefer the verified typed records, while the legacy parser remains a fallback for incomplete migrations. The old dual-write `AsistenteUpdateDAO.save` and `TeamPlayerDAO.saveWithRelational` APIs remain only as transitional compatibility surfaces; production update code uses the typed-only transaction.
- `app_user` stores account identity/metadata and references `app_user_account`, whose known values are stored in named columns. Unknown future account values remain in the ordered `app_user_account_extension` relation.
- Training configuration is stored in `user_training_round` with typed formation, demarcation, coach-skill and level columns; unknown trailing values are kept in `user_training_extension`. The old `user_training` table is consumed only by the upgrade/import path and removed after successful conversion.
- `UsuarioBO` reads typed account fields and typed training-round records and writes them through `UserDAO.SaveData.fromRelationalData`; runtime account/training writes no longer build comma-delimited payloads. `UserAccountCodec` and `UserTrainingRoundCodec` retain legacy parsing/diagnostic views for import and compatibility tests.
- `Usuario` still exposes its legacy list constructor and `serializar()` compatibility method. The application persistence path no longer calls the string serializer, but replacing the positional model hydration boundary with a fully named account DTO remains a cleanup item.
- `team_player_extension`, `user_property_extension`, and the generic `legacy_properties_entry` preserve arbitrary property keys. Their remaining runtime consumers must be inventoried before removing the generic Properties facade.
- `SqlitePropertiesStore` still exposes a Properties-compatible database facade. It must be restricted to the legacy import path and removed from normal application persistence.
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

Declared fields include account identity and Sokker credentials, team identifiers, current rounds, locale/country, account flags, training-by-round configuration, coach and assistant levels, skill projection factors, display preferences, sum-skill thresholds, scout relationships, and notes.

The runtime account table is `app_user_account`; it stores the 69 known non-login fields in named columns, while `app_user` holds login, notes, deletion metadata and account/test-user relationships. Unknown fields beyond the known account columns remain ordered in `app_user_account_extension`. The former automatic-update credential and obsolete plaintext-password slot are cleared during import and never emitted by the runtime field writer. Training is normalized separately into `user_training_round` and `user_training_extension`; scout membership is normalized into `user_scout_owner` and `user_scout`. The legacy `*` sentinel is retained as metadata for compatibility views, not used as a runtime payload boundary.

## Target model (to be finalized from source semantics)

- `app_user` plus `app_user_account`: account identity/metadata and named account fields.
- `user_training_round` plus `user_training_extension`: one typed row per user and round, with independent formation values, legacy demarcation, coach skills and assistant/junior levels.
- `team_player_relational`: one typed player/junior record per team/player/type.
- `team_player_snapshot`: ordered typed snapshot rows for the current record and its locally owned history chain.
- `team_player_snapshot_extension`: ordered unknown legacy fields attached to their exact snapshot; external former-club chains remain references loaded on demand, never copied into the destination.
- Player group tables remain relational and should reference the canonical player identity.
- FactorX tables remain relational; any duplicated player attributes should be reviewed for whether they are snapshots or derived display data.
- Any remaining operational property documents must be mapped to explicit typed tables/columns before the generic Properties store is retired.

Names and exact columns are provisional until the full field and behavior audit is complete.

## Player relational mapping: concrete column contract

The field audit is now sufficiently specific to define the player side of the target schema. This is a design contract for the coordinated cutover, not a DDL migration by itself.

### Canonical player row

`team_player` is the player record for one Asistente roster dataset, keyed by `(tid,pid,record_type)`, where `record_type` distinguishes `PLAYER` (current roster) from `PLAYER_HISTORY` (players archived after leaving the current roster). This distinction is not the player's recursive skill history: a row in either dataset owns its own ordered snapshots. Keeping `record_type` in the key also avoids assuming that a player PID can never appear in both datasets during a transition. The row owns the fields emitted once by `serializar(true)`:

| Column | Java source | Null/default semantics |
|---|---|---|
| `name` | `nombre` | Required for a parsed current player |
| `position` | `demarcacion` | Nullable |
| `country_id` | `pais` | Nullable only if source permits; preserve exact parsed value |
| `observed_at` | `fecha` | Nullable; parse using the legacy date parser |
| `skills_updated` | `actualizado` | Boolean |
| `cards` | `tarjetas` | Legacy parser defaults empty to 0 |
| `national_team` | `nt` | Nullable |
| `injury` | metadata `lesion` | Nullable; current snapshot injury remains independently stored |
| `for_sale` | `en_venta` | Nullable |
| `notes` | `notas` | Empty/null normalized as the entity currently does; legacy writer replaces commas with dots |
| `salary` | `salario` | Nullable integer |
| `height`, `weight`, `bmi` | `altura,peso,IMC` | Nullable integers; retain source units |
| `talent` | `talento` | Nullable decimal; do not coerce to float |
| `highlight` | `destacar` | Boolean |
| `color` | `color` | Nullable; legacy `#` sentinel means no color |
| `previous_owner_login` | login encoded in `usuario2` | Nullable reference text only; not proof of consent |
| `is_bot` | `bot` | Boolean |

Additional nullable `transfer_round` is reserved for `jornada_traspaso`, but legacy player CSV does not contain it. The importer must leave it NULL unless an independently verified source supplies it. Do not infer it from `previous_owner_login`. Until the full typed player migration, the runtime stores this verified boundary in `player_transfer_provenance(destination_tid,pid,transfer_round)`; this interim relation does not yet replace the planned owner-history model.

### Ordered player snapshots

Use `team_player_snapshot`, keyed by `(tid,pid,record_type,snapshot_index)` with a composite foreign key to the matching `team_player` roster row. The explicit index preserves chain order and avoids assuming that round is unique. Add a lookup index on `(tid,pid,record_type,round_no,snapshot_index)`.

Typed snapshot columns:

- chronology/value: `round_no, age, value`;
- skills: `stamina, pace, technique, passing, goalkeeping, defending, playmaking, scoring`;
- condition/training: `injury, form, training_position, training_minutes, advanced_training`;
- NTDB: `experience, tactical_discipline, teamwork`.

Use nullable integer/real columns according to the Java type and preserve decimal precision for `training_minutes`. The optional injury and NTDB blocks must be parsed using their legacy leading-minus sentinels; absence is NULL, not zero. `advanced_training` is NULL for rounds before the feature existed, rather than false. Training position/minutes remain present in full rows but are omitted from the main-page projection.

The main-page query should join only `team_player` and the newest one/two `team_player_snapshot` rows required by the current display. It must not fetch the entire history chain. The detail/history query loads all ordered snapshots only when requested. This replaces the existing 78-token CSV CTE with a real typed projection.

### Import diagnostics and opaque tails

Unknown trailing tokens and malformed historical tails are currently retained by `campos_extra_serializacion`. They must not be discarded or reintroduced as a runtime CSV field. During import, store each unrecognized token separately in an import-diagnostics relation keyed by source path, PID, snapshot index and token index, including the original token and a reason code. The source Properties file remains untouched. An import is not marked fully verified while unresolved diagnostics exist; a later importer version can reprocess the original source without data loss.

The parser must first apply the exact `Jugador` constructor compatibility grammar (metadata sentinels, optional injury, optional NTDB block, round-dependent advanced-training flag, duplicate-round handling and terminal `*`). It then maps the parsed object chain into these rows. A guessed fixed-width split is not acceptable.

### Dataset ownership

`PLAYER` and `PLAYER_HISTORY` are two roster datasets in the existing Asistente update contract: the latter contains archived/departed players, each with its own current state and recursive skill snapshots. They must remain distinguishable in the relational key. Do not reinterpret `PLAYER_HISTORY` as the snapshot table. The four-way update transaction must replace current players, archived players, current juniors and archived juniors atomically. Likewise, the four-way update transaction must replace current players, player snapshots/history, current juniors and junior history atomically. This mapping is a prerequisite to removing the current `record_type/snapshot_round/serialized_data` design.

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
- Original production files are never deleted or modified by import or activation; no source-retirement operation is exposed.
- Before import, LegacySourceBackup creates sqlite-migration-backup.zip in each data root, with a manifest of every included relative path, size, modification time and SHA-256. The archives and source inventory are revalidated before activation and on every restart; missing, changed or newly added files prevent activation.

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

### Player parser compatibility details verified against the constructor

The legacy player parser is not a single fixed-width CSV schema. The importer must reuse or faithfully isolate the constructor's compatibility rules:

- The first record starts with the 20 metadata slots listed above; historical records omit that metadata and inherit name/demarcation/user context.
- The optional injury field is recognized by a leading minus sign before the form field.
- The optional NTDB block is recognized by a leading minus sign before experience, followed by discipline and teamwork.
- Training demarcation and minutes are present in full reads but intentionally skipped by the summary constructor.
- The advanced-training flag is present only for rounds at or after `JORNADA_NUEVO_ENTRENO`.
- The recursive history terminates with `*`; unknown trailing values are captured in `campos_extra_serializacion`, and malformed historical tails are tolerated by retaining the unparsed tail rather than rejecting the current player.
- Metadata values such as salary and talent use leading-minus sentinels to distinguish newer layouts from older ones. Empty and null-like values have field-specific defaults (`tarjetas` defaults to zero, while several other fields remain nullable).

Therefore the one-way importer must first parse each legacy document with the exact legacy grammar and only then map the resulting object graph to typed rows. It must not implement a positional `split` with a guessed fixed column count. The importer should report malformed optional blocks and unknown tail fields with `(source_path,pid,round,index)` diagnostics, while preserving the original source file unchanged.

### Runtime transaction boundary verified

`AsistenteBO.actualizar_jugadores` currently builds four complete datasets (current players, player history, current juniors, junior history) and calls `AsistenteUpdateDAO.save`. That DAO performs optimistic concurrency checks against all four current datasets and the user's `updated_at`, then commits the four replacements and the user's new jornada marker in one SQLite transaction.

The native cutover must preserve this atomicity and optimistic concurrency contract with typed row sets. Comparing serialized maps is not an acceptable substitute after the cutover; compare canonical typed records (including nullable fields and ordered snapshots) and reject the entire update if any dataset or the account changed concurrently. Summary reads must use a typed projection and remain lazy for older snapshots; per-player expansion may load the full snapshot chain.
### Current schema/DAO blockers

- `team_player.serialized_data` remains `NOT NULL`; `TeamPlayerDAO.save/load/loadSummary` still operate on player/junior CSV strings. `loadSummary` uses a recursive SQL CTE to cut the serialized payload to 78 fields. Replace this with typed projection queries.
- `app_user.serialized_data` is removed after the account import. Known account values are in `app_user_account`; ordered unknown values are in `app_user_account_extension`.
- `user_training.serialized_data` is removed after conversion. Runtime reads/writes use `user_training_round` and `user_training_extension`.
- `UsuarioBO` no longer splits account or training CSV strings and no longer calls `Usuario.serializar()` on runtime saves. The remaining positional list constructor is a model-hydration compatibility boundary, not a persisted payload.
- Historical note (superseded): this audit was written while the implementation still used a serialized player shadow table and intermediate schema versions. The current implementation is described in **Estado de implementación** above; none of the historical schema versions below are supported upgrade targets.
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
## User and operational-property mapping

### User main record: exact known fields

The current Usuario constructor/serializer pair establishes this typed field inventory (names below are semantic, not final SQL identifiers):

- Identity/authentication: `login`, `password`, `login_sokker`.
- Team selection: `tid`, `tid_nt`, `def_tid`, `equipo`, `equipo_nt`.
- Update state: `jornada`, `jornada_nt`, `intentos_fallidos`, `ntdb`, `recibir_ntdb`.
- Locale: `locale`, `countryID`.
- Projection factors: `factor_edad`, `factor_edad_rapidez`, `factor_habilidad`, `factor_talento`, `factor_residual`, `factor_formacion`, `factor_rapidez`, `factor_tecnica`, `factor_pases`, `factor_porteria`, `factor_defensa`, `factor_creacion`, `factor_anotacion`.
- Sum-skill thresholds: 28 values, the Cartesian product of positions `gk/def/mid/att` and skills `rapidez/tecnica/pases/porteria/defensa/creacion/anotacion`.
- Player display preferences: `mostrar_salario`, `mostrar_experiencia`, `mostrar_disciplina_tactica`, `mostrar_trabajo_en_equipo`, `mostrar_altura`, `mostrar_peso`, `mostrar_IMC`, `mostrar_banquillo`, `mostrar_suma_habilidades`.
- Additional persisted account data outside the positional serializer: `notas`, `account_deletion_requested_at`.

The constructor supports older shorter payloads with conditional sections and defaults. Import must invoke the legacy constructor or an equivalent parser preserving its version gates and defaults. The current writer purges the automatic-update secret from the persisted CSV, even though the entity has an `actualizacion_automatica` field; the old encoded value can still exist in production files. Import must explicitly detect and report it, not silently persist plaintext or accidentally resurrect it.

The serializer writes the obsolete empty plaintext-password slot and Base64-encodes the automatic-update secret slot. The new model must not retain obsolete plaintext fields. Authentication credentials and any Sokker credential need a documented secret-storage decision; at minimum they must not appear in diagnostics, migration reports or logs.

### Training normalization

The legacy training row is keyed by `(login,round_no)` and represents:
- Four independent `TIPO_ENTRENAMIENTO` values (the newer format stores all four as a hyphen-delimited group).
- Legacy `DEMARCACION` for pre-new-training rounds.
- Eight coach skills (the eight values emitted by `Jugador.serializar_entrenador()`).
- Assistant level and junior level (`BigDecimal`).

Recommended relational shape: `user_training(user_id,round_no,training_type_0..3,legacy_demarcacion,coach_pid_or_inline_skills,assistant_level,junior_level)` with nullable fields where a round predates or does not use a value. If coaches are not Sokker team players and have no stable PID, store their eight typed skills in a dedicated `user_training_coach` row rather than inventing a player FK. Preserve the union of rounds from all four training maps.

### Scout relationship

The `NTDB.properties` document is not an opaque configuration blob: each key is an owner login and its comma-separated value is the list of scout logins. It is read by `UsuarioBO.cargar_scouts`, written by `ActualizarConfiguracion`, and cleaned by `AccountDeletionService`. The update action only changes this list when the selected default team is a national team (`def_tid <= NtdbBO.MAX_ID_SELECCION`) and the request actually includes the `scouts` parameter; saving ordinary club configuration must not erase it. Replace it with `user_scout(owner_user_id,scout_user_id)` with a unique composite key and FKs to `app_user`. Account deletion must delete outgoing and incoming links transactionally. Lazy loading can remain, but it should query this table rather than parse a Properties map.

### Other general Properties documents in the Asistente domain

Call-site search found these remaining named documents and their concrete semantics:

- `IPs.properties`: per-IP failed-login penalty counters. Read/modified by login/error handling, decremented periodically by `ServletContextListener`, and cleared by `LimpiarIPs`. Replace with `login_ip_penalty(ip PRIMARY KEY,penalty,updated_at)`; use atomic SQL increments/decrements to avoid lost updates between requests.
- `URLs.properties`: lookup URLs consumed by `faq.jsp` and `ntdb_menu.jsp`. This is application configuration, not entity persistence. Put supported keys in typed application configuration (or a deliberately small `app_setting` table) and keep deployment defaults separate from mutable user data.
- `NTDB.properties`: scout membership only, as described above.
- Account `.properties`: `usuario`, `notas`, `account_deletion_requested_at`, `entreno_<round>` and possibly unknown extension keys. The first three and training belong in typed account tables. Unknown keys must be inventoried from real production copies before the importer drops generic extension storage.
- Team `.properties`: numeric PID keys are player/junior records; non-numeric keys include player-group assignments and potentially other metadata. The current importer stores every non-PID key in `team_player_extension`; classify all observed keys and map supported ones explicitly. The group value is currently the third comma-separated player field, and group assignments are already normalized into `player_group_assignment`.
- FactorX `.properties`: handled by `FactorxDAO` into `factorx_player` and `factorx_formation`; unknown keys are copied to `factorx_property_extension`. Complete its key inventory and either map each live key or fail import with an actionable diagnostic before removing the extension table.
- External `iberica.properties`: explicitly imported from `JugadorBO.PATH_BASE`; its key semantics and lifecycle must be inspected separately because it is outside the Asistente root.

`Util.cargar_properties/guardar_properties` route generic file-shaped APIs to `SqlitePropertiesStore`; replacing this facade requires changing all of the above callers, not only the entity BOs.

### Source-retention risk discovered and removed

The earlier implementation exposed `retireImportedSource` and could delete files after checking their checksum. Those destructive methods have now been removed. The native importer and activation path never delete or overwrite original production files. A migration marker alone is not proof of data equivalence, so source copies remain available for independent verification.

## Proposed relational schema boundaries

1. `app_user`: typed account columns listed above, plus `notes`, deletion timestamp and audit timestamps. Store passwords/credentials only according to the security decision; never duplicate legacy automatic-update plaintext.
2. `user_training`: one row per account and round; four independent training type columns and legacy formation where applicable.
3. `user_training_coach`: one row per account and round with the eight coach skill values when the coach is an inline trainer rather than a canonical team player.
4. `user_scout`: normalized owner/scout account relation.
5. `team_player`: canonical current player attributes, keyed by `(tid,pid)`; separate `player_history` keyed by `(tid,pid,round_no)` (or a stable snapshot ID if multiple snapshots can share a round).
6. `team_junior`: current junior fields and `junior_history` for dated snapshots. Keep junior-only fields separate from player skills; do not fabricate skill values for juveniles.
7. Team ownership/transfer history: model only after tracing `usuario`, `usuario2`, `jornada_traspaso`, `equipo` and account-transfer behavior. Current CSV metadata alone does not prove a complete ownership history.
8. `login_ip_penalty` and a narrowly scoped application configuration table replace `IPs` and supported `URLs` keys.
9. FactorX remains its own database domain, with a completed typed mapping for every supported legacy property key.

The final relational schema is now created directly. There is deliberately no migration chain for intermediate development SQLite schemas; unsupported schema versions are rejected. Nullable/default semantics and real-world field coverage still require validation against the actual production .properties inventory before activation.
## Resolution of model fields absent from the legacy serializers

Cross-reference of declarations, call sites and the actual CSV writer gives the following classification. This prevents treating every Java field as persisted state:

| Field(s) | Observed lifecycle | Persistence decision |
|---|---|---|
| `equipo` | Assigned from the team/user context during player loading and refresh; not emitted by `Jugador.serializar`. | Canonical team display/name belongs to team/account metadata or a team snapshot, not an assumed player-owned field. Confirm whether historical display names are required. |
| `jornada_traspaso`, `usuario2` | Transfer-specific calculation context. `NOTAS.txt` documents that the former user is retained in `usuario2` and the round boundary determines which user supplies training history. | Requires explicit transfer/ownership interval data, likely `player_owner_history(tid,pid,owner_user_id,valid_from_round,valid_to_round)`. Do not drop these because the fixed player CSV omits the round boundary. |
| `talento_min`, `talento_max` | Calculated by `calcular_talento2`; rendered in training UI when exact talent is unavailable. | Derived/cache state, not a base player column unless calculation cost proves a need. |
| `icono` | Set by `JugadorBO` for current lineup/bench display. | UI-derived; do not persist. |
| `edicion` | Set while loading FactorX edition data. | FactorX scope/edition key, not an ordinary Sokker player property. |
| `juvenil` | Attached in `Asistente` by matching a player's name to a loaded junior and calculating junior levels. | Derived association; keep junior source record separately, do not duplicate it inside player persistence. |
| `nivel_min`, `nivel_max`, `m`, `n` on `Juvenil` | Used by junior level/talent calculations and derived from history. | Derived values unless a dedicated calculation audit proves otherwise; the historical snapshots are the durable input. |
| `puntos`, `total_entrenamientos2`, `login_duenyo` | Calculation/session context; `login_duenyo` is explicitly transient. | Not part of core persistence. Training data should be recomputed or stored in a separate normalized training-history table only if it is durable source data. |

`jornada_traspaso` is the critical exception: although not present in the fixed serializer, it changes which account's training data is used by `getUsuario_jornada()`. The transfer interval must be found in the real production data and/or other legacy properties before migration. If production files do not contain it, migration cannot reconstruct that behavior and must report the affected players rather than silently defaulting.

Likewise, FactorX has its own player snapshot model and must not be conflated with the ordinary team-player entity. FactorX's `edicion` is represented by its relational key `(scope,record_type,edition,snapshot_round,pid)`.

## Additional user/operational call-site verification

The user/training path has now been checked against the actual source methods:

- `UsuarioBO.leer_usuario` now hydrates account values from named relational columns exposed as an ordered compatibility field list, and reads training rounds from typed `RoundData` records. Old rounds use `training_type_0` plus `DEMARCACION`; new rounds encode four independent training types.
- `UsuarioBO.preparar_guardado` builds typed round records from the union of all four training maps plus demarcation, coach and assistant/junior level maps. A round with only formation 2/3 populated, or with only coach/level data, must survive normalization.
- `Jugador.serializar_entrenador()` emits **eight semicolon-separated integers** in this exact order: condition, speed, technique, passing, goalkeeping, defending, playmaking, scoring. It is not a player CSV row and should be mapped to eight nullable integer columns.
- Assistant and junior levels are decimal values. Preserve their decimal precision; do not coerce them to integer/float.
- The current account writer deliberately clears the retired automatic-update secret slot. A separate historical compliance design in the repository confirms the automatic-update feature is retired. The relational importer should discard that secret after recording a non-sensitive diagnostic count; it must never log or persist the decoded value. The normal Sokker login credential is a different concern and remains subject to its existing authentication contract.

### IP penalty call sites

The original IP penalty call sites used distinct increments (1 for assistant login attempts, 4 for other Asistente/SETE authentication failures) and a daily decrement. The live handlers now use atomic LoginIpPenaltyDAO upserts; the daily 08:00 decrement and administrative clear paths also use the DAO, preserving thresholds and cadence.

### Account deletion and scout updates

NTDB.properties is now a read-only import source. ActualizarConfiguracion, UsuarioBO.cargar_scouts and AccountDeletionService use UserScoutDAO and normalized outgoing/incoming relationships. Account deletion removes both directions before deleting the account; the deletion manifest uses typed account team IDs rather than inferring ownership from legacy filenames.

### Import safety correction

The earlier `UserDAO.migrateLegacy` and `TeamPlayerDAO.migrateLegacy` implementations had source-retirement side effects. Those calls and the retirement API have been removed. Original production files remain untouched; a completed migration marker alone is insufficient evidence of data equivalence.

### Implementation boundary

The account/training, team-player/junior, group, Factor X, IP penalty, application URL and scout runtime paths now use typed DAOs. The positional Usuario projection remains only as an in-memory compatibility boundary for existing constructors/serializers; it is not stored in SQLite. Remaining work is production inventory, end-to-end import verification and the operational cutover.

### Scheduled IP cleanup timing

The IP penalty decrement is not a generic periodic task: `ServletContextListener.borrar_backups_y_logs_antiguos()` runs in the daily 08:00 worker and subtracts exactly one from every penalty, deleting entries that reach zero. Preserve that once-per-day cadence and decrement semantics in the SQL implementation. The cleanup is currently coupled to log pruning and a Sokker browser session; decouple only the IP SQL operation, without changing the unrelated daily maintenance schedule.

### Source retention behavior verified

The old `SqlitePropertiesStore.retireImportedSource` implementation verified a checksum and then deleted the original file. This was a real destructive behavior. Both retirement methods have now been removed from the store, and no import path can invoke them.

## First migration-safety correction implemented

The user, team-player, Factor X and generic import paths retain their source files byte-for-byte. The source-retirement methods themselves have been removed, not merely omitted from the normal migration path.

`.github/harness/SqliteUserRoundTripHarness.java` now verifies that the original account properties file still exists and that its bytes are unchanged after import. The Java 8 workflow was triggered for this change (run 1145); its result is pending at the time of this documentation update.

The account/training relational runtime cutover is now implemented: `app_user.serialized_data` and `user_training.serialized_data` are removed after successful import, and normal reads/writes use named account columns and typed training-round rows. The old format remains supported only for importing existing installations and compatibility diagnostics.

The same source-retention correction also covers Factor X: `FactorxDAO.migrateLegacy` no longer retires current, historical, snapshot or formation files after import. `FactorxPlayerModelHarness` now asserts that all four source document types remain present. Thus none of the three entity import paths (users, team players, Factor X) deletes production source files as a side effect of migration.

## Follow-up audit: test-user persistence and transfer context

A final call-site check confirms that the test-user configuration is already deliberately persisted by the runtime flow: `Grabar` creates `prueba/<tid>`, assigns it to the PID 0 player as `usuario2`, and calls `UsuarioBO.grabar_usuario(usuario2)`. `ActualizarEntrenamiento` subsequently edits the training maps on that same `usuario2` and saves the player update. Therefore the native cutover must preserve the TEST user and its independent training rows in the same transaction as the PID 0 player update; treating it as a synthetic in-memory context would lose training changes.

The transfer context has a different status. `Jugador.serializar(true)` stores the previous account login (`usuario2`) but does not store `jornada_traspaso`. A repository-wide source search finds no assignment or setter call for `jornada_traspaso`; its only executable use is the conditional in `getUsuario_jornada()`. The field is therefore dormant in the current source tree, but it is retained in the target model as nullable transfer metadata so that the native schema does not foreclose the documented historical behavior. No value can be reconstructed from the current serialized player documents alone. Import must leave it NULL and report that the legacy source did not contain a transfer boundary; it must not infer a round.

This closes the source-call-site audit for the test-player/transfer distinction. It does not close the production-data inventory for unknown non-numeric team property keys or FactorX extension keys; those still require inspection of representative production files before generic extension tables can be retired.


## Transfer training continuity (planned feature; legacy development was incomplete)

The intended behavior is feasible, but it is not a simple copy of the previous club's training configuration. Training history is interpreted in the context of the club that owned the player in each round. The player page should expose one chronological, concatenated training history while retaining the provenance and editability boundary internally.

### Domain model

Use an explicit ownership/transfer interval relation, provisionally `player_owner_history`, keyed by player identity and effective round. Each interval records:
- player identity (`tid,pid`, or the final canonical player FK);
- owning account/team for that interval;
- `valid_from_round` inclusive and `valid_to_round` exclusive (NULL for the current interval);
- whether the former club authorized sharing its training history with the destination club;
- transfer/source metadata needed to audit how the interval was established.

The effective boundary is `jornada_traspaso`: it is the first round whose training belongs to the destination club (the round of the new club's training configuration). The boundary is inclusive for the destination: for a queried round strictly before it, resolve the former owner; from that round onward, resolve the current owner. This must match the dormant legacy condition in `Jugador.getUsuario_jornada()` (`jornada < jornada_traspaso`). With multiple transfers, resolve the interval for each round, not merely the immediately previous owner.

The user's functional requirement is that the former club must have allowed its training to be shared. The account-level opt-in is implemented in the settings UI and persisted as `training.former_club_sharing` in the existing SQLite account-extension table; missing values default to false, and the positional `Usuario` serialization remains unchanged. `Jugador.getUsuario_jornada()` now applies the bilateral check at the common training-source selection point: for positive player IDs, origin training is selected only when the snapshot is strictly before the known boundary and both account preferences are enabled. Missing account, boundary, or round data fails closed to the destination account. Test players (PID <= 0) retain their auxiliary-account behavior. This does not establish transfer provenance or populate `usuario2`/`jornada_traspaso`; those remain prerequisites for real transferred players.

Training configuration remains owned by the account and round in `user_training`; it must not be copied into the destination account. For each player/round, the training-history resolver:
1. finds the owner interval effective for that round;
2. checks the sharing authorization for historical intervals;
3. loads that owner's training configuration for the same round;
4. evaluates/displays the player's training using that configuration and the relevant player snapshot;
5. returns a unified chronological sequence with provenance (owner/club and source round) retained.

The UI may render the result as a seamless single history. The provenance is still required so that editing can be enforced correctly: rounds owned by a previous club are read-only; only rounds in the current club's interval may be edited. Attempts to save a historical round must be rejected in the service/DAO layer too, not merely hidden or disabled in the JSP.

### Privacy and missing-data rules

- The current account-level preference is revocable and is checked whenever the training source is resolved. If either club opts out, the resolver selects the destination account for every snapshot round; it does not expose the former account's training. The transfer provenance is retained so that re-enabling both preferences can restore the pre-transfer source without rediscovering the transfer.
- When both clubs authorize sharing, a missing historical training round/configuration remains a genuine gap and must be reported; do not synthesize a result from another round or silently copy training data.
- Preserve the former account's training rows while they are referenced by a shared player history. Account deletion and retention rules must explicitly handle these references; cascading deletion must not silently erase training that is still legitimately shared.
- Preference changes affect newly resolved histories immediately. Any long-lived in-memory player/history cache must be invalidated or rebuilt when either account changes this preference; cross-session cache invalidation remains to be verified.
- Multiple transfers require non-overlapping ownership intervals and deterministic boundary semantics; the current implementation and tests cover only a single former-club boundary.

### Legacy compatibility and migration

The current source tree has a dormant `jornada_traspaso` conditional in `Jugador.getUsuario_jornada()`, and the player serializer retains `usuario2` but does not persist `jornada_traspaso`. There is no source assignment to that field. Therefore the intended behavior cannot be reconstructed reliably from the existing serialized player payload alone. The importer must not infer a transfer boundary or sharing consent from the presence of `usuario2`. It should preserve any independently verified transfer evidence, otherwise mark the history as unresolved and leave the feature inactive for that player until its ownership boundary and authorization can be established.

### Implementation and acceptance gates

Implement this after the native player and user/training schemas are in place, because the resolver depends on typed player snapshots, ownership intervals, and normalized training rows. Before enabling it:
1. finish tracing transfer creation/update flows and locate any real production source for transfer round and sharing permission;
2. finalize whether consent is immutable per transfer or revocable, and define account-deletion retention;
3. implement an interval resolver that handles zero, one, and multiple transfers without overlapping intervals;
4. test the exact boundary: previous-owner training before the effective round, destination-owner training from that round onward;
5. test that previous-owner rounds render but cannot be modified, including direct save requests;
6. test denied sharing, missing historical configuration, missing player snapshots, and multiple transfers;
7. verify that the concatenated view is chronologically identical to the independently resolved per-owner segments and does not duplicate or skip a round.

This is a planned enhancement, not existing working behavior. It must not block the initial relational persistence cutover, but the target schema should reserve the ownership-history relation and must not discard `usuario2` or the nullable transfer-boundary concept.


### Junior relational mapping confirmed from Juvenil

The source confirms a separate compact model; it must not be represented as a player with empty skills.

- The first row stores `name` and `field_player` once.
- Each ordered snapshot stores `round_no,age,level,weeks`.
- The recursive `original` chain is ordered history, just as for players, but its durable attributes are only those four values.
- The constructor does not use a terminal `*`; if trailing values remain after a valid snapshot, they are currently retained as opaque extra fields. The importer must diagnose and retain those tokens in its import-diagnostics relation.
- `nivel_min,nivel_max,m,n` are calculated by `calcular_niveles()` from the snapshot chain. They are not serialized and must be recalculated after hydration; do not persist them as source-of-truth columns.

Use a `team_junior` row keyed by `(tid,pid,record_type)`, where `record_type` distinguishes `JUVENILE` from `JUVENILE_HISTORY`, and a child `team_junior_snapshot` keyed by the same identity plus `snapshot_index`. The four collection types remain independently replaceable within the existing single update transaction.

### Roster history distinction verified in AsistenteBO

A direct call-site inspection of `leer_jugadores` and `grabar_jugadores` confirms that the `historico` boolean selects `PLAYER_HISTORY` as a separate collection of archived players. When a player leaves the active team, the whole `Jugador` object (including its own `original` chain) is moved into that collection. The `original` chain is the chronological skill history for that archived player. Therefore the schema needs both a roster classification (`PLAYER`/`PLAYER_HISTORY`) and child snapshot rows; these concepts must not be conflated. The same distinction exists for `JUVENILE` and `JUVENILE_HISTORY`.


### Assistant player labels (demarcations) versus Sokker positions

The player-facing "demarcation" is an Assistant-owned classification label, not a Sokker training position. The two concepts must remain strictly separate in the native model and UI:

- Sokker position/formation is the source data used for match and training calculations. It remains the fixed four-value domain GK/DEF/MID/ATT (including the separate training-position history).
- Assistant labels are free-text grouping labels. The six built-in labels (GK, DEF, MID, ATT, BENCH, OTHER) always exist and cannot be deleted. Each account may create, rename, reorder if supported, and delete its own custom labels. Names are plain text; they must never be parsed as Sokker position enums or used by training calculations.
- A player's Assistant label assignment is an account preference. The native assignment model must preserve per-account independence for custom labels and must not let roster refresh overwrite an existing user's choice. The built-in defaults can continue to provide the fallback grouping when no explicit account assignment exists; custom labels and their assignments belong to that account.
- When a player first appears and has no Assistant label assignment, initialize the label from the Sokker formation of that player's most recent eligible match, mapped to the corresponding built-in label. Preserve the current update behavior: only initialize when no Assistant label is already assigned; never reset a manually changed label on later match or roster updates. Important audit finding: the current implementation iterates the `matches-team` response and assigns the first formation it encounters, but it does not explicitly compare match rounds or sort by date. Therefore the code relies on the endpoint's response order being newest-first; this has not yet been verified against live match data. The implementation must explicitly establish the maximum eligible match round (or verify and assert the API ordering) rather than silently inheriting that assumption. Do not use training position or an inferred current formation.
- The current implementation has this defaulting logic in `AsistenteBO.obtener_entrenamiento` (and the older commented implementation): it reads each player's `playerStats/formation`, converts it to Sokker's `DEMARCACION`, and assigns it only when `Jugador.getDemarcacion()` is null. The same match formation is independently used for training-minute calculations; that training logic must remain unchanged.
- Existing legacy player payloads only encode the six built-in Assistant enum values. Import those assignments as built-in labels. There is no legacy representation for custom labels, so do not invent any. New custom labels are created after import by their owning account.

The current `player_group` / `player_group_assignment` schema is a useful starting point, but the target semantics must explicitly distinguish immutable built-in labels, account-owned custom labels, and per-account assignments. In particular, do not derive an account's current classification from the shared team roster's serialized CSV after cutover.
 
#### Reuse of the existing player-group schema

The existing `GrupoJugador` model and `player_group` tables are the current relational foundation for the Assistant labels described above; they must not be duplicated with a second category catalog. `GrupoJugador` is distinct from the tournament/league `Grupo` entity, but semantically it represents player display labels and is therefore the candidate implementation for customizable Assistant demarcations.

The current DAO already provides account-owned custom labels, case-insensitive name uniqueness, rename/delete, and per-account assignment overrides. Before exposing it in the UI, align these details with the required contract:

- Keep the six built-in labels immutable and always available. Their localized names remain resource keys.
- Custom labels are owned by the account and assignments to them are account-specific.
- A built-in label selected manually should also be an account-specific assignment, not a team-wide mutation. The current `asignarGrupo` implementation instead deletes the account override and changes the shared team assignment for built-ins; this is incompatible with the required per-user classification and must be corrected.
- Resolve each player's effective label as: account-specific explicit assignment first; otherwise the legacy/default label derived from the player's Sokker last-match formation. A custom assignment must never change the Sokker formation or training position.
- Deleting a custom label should remove only that account's assignments to it. The player remains and falls back to the default Sokker-derived built-in label (or unassigned if no formation can be established).
- Existing `player_group_assignment` currently supports nullable `user_id` shared assignments and per-account overrides. After migration, stop writing shared assignments for Assistant labels; preserve shared rows only as legacy import evidence until safely migrated, then remove them if no other feature depends on them.
- `obtenerAsignaciones` now reads `team_player_relational.assistant_demarcation` first. The legacy third-field parser is retained only for PIDs that have not yet been backfilled; a typed NULL is authoritative and does not fall back to stale CSV. Remove that fallback when the legacy player table is retired.
- Existing `jugadores.tag` and `asistente.jsp` still render six fixed enum-based tables and the bulk action accepts only `DEMARCACION_ASISTENTE`. The UI must instead load the account's ordered labels, render one section per label plus an unassigned section, and pass a validated group ID for individual/bulk assignments. Do not use a free-form label string as the assignment identity.
- The current player refresh deletes and recreates all `team_player` rows. Label assignments must remain in `player_group_assignment`, independently keyed by `(user_id,tid,pid)`, so refreshes, history rewrites, and temporary player omissions cannot erase them.

The existing DAO currently creates an `app_user` placeholder when queried. This is acceptable only if the login has been authenticated and is normalized consistently; account/team authorization for the supplied TID must be enforced in the DAO before allowing assignment writes. The current DAO does not validate that the caller owns or is authorized for the requested TID.

### Player-group persistence and account/team ownership audit

The current player-group implementation is a separate domain from the tournament Grupo entity. GrupoJugador represents the six built-in display groups and user-created display groups; do not conflate it with league/competition groups.

The existing SQLite relations have these observed semantics:

- player_group.user_id IS NULL identifies the six shared built-in groups. code is one of GK, DEF, MID, ATT, BANQUILLO, OTRA; their names are resource keys and their order is fixed.
- A custom player_group has a non-null user_id, a null code, and a case-insensitive unique name within that account. Deleting the account cascades its custom groups.
- player_group_assignment identifies a player by (tid,pid). A null user_id is a team-shared assignment; a non-null user_id is an account-specific override. The DAO resolves shared assignments first and then lets the account-specific row override them.
- The triggers enforce that the assignment owner matches the group owner. Partial unique indexes permit one shared assignment per player and one override per account/player.
- Removing a custom group cascades its assignments, after which the shared/default positional group becomes visible again. Deleting an account removes its custom groups and account-specific assignments but leaves shared assignments intact. Deleting a team explicitly removes all its assignments.
- Assignments deliberately have no foreign key to the current player row. Roster refresh replaces player records; coupling assignments to those rows with ON DELETE CASCADE would silently discard classifications on every refresh or temporary roster omission. Keep assignment lifetime independent from roster-row replacement, and define any explicit stale-assignment cleanup separately.
- PID 0 (the test player) is excluded from group assignments by the positive-PID constraint.

The built-in positional defaults now use the typed `assistant_demarcation` column, with a strictly per-PID legacy fallback for rows not yet backfilled. The fallback is transitional and must be removed with `team_player.serialized_data`; a typed NULL suppresses the old CSV value.

Account identity and team identity are distinct. The user serializer currently carries the Sokker TID in its fourth comma-delimited field (zero-based index 3), and multiple principal accounts can legitimately share a TID. Custom group ownership must remain tied to the individual app_user.user_id, while shared assignments remain keyed by the team TID. The native account schema therefore needs a typed team ID and a migration/validation rule that preserves multiple accounts for one team. The group DAO must also validate that a caller is authorized for the requested TID; today its public methods accept an arbitrary TID and validate group ownership, but do not themselves verify the account/team relationship. Do not rely solely on the JSP/session to enforce that boundary.

The existing obtenerOCrearUsuario helper can create an app_user identity row before the account importer has populated its serialized account data. This is currently intentional for group use and must be preserved as an identity-upsert behavior in the native account DAO, not mistaken for a complete account record. Account listing/counting already excludes rows without imported account payload. During the cutover, ensure group references retain the same user_id when the placeholder is enriched, and ensure deletion/cascade semantics continue to distinguish principal accounts from shared team data.

The DAO's default-group assignment path removes the caller's account override and replaces the shared (tid,pid) assignment. This is a team-wide change, unlike assigning a custom group, which is account-local. Preserve this distinction only if confirmed as the intended UI contract; otherwise change the operation semantics and harness together. Add tests for two principal accounts sharing one TID, including one account changing a shared default and the other account's observed result, so that the team-wide effect is explicit rather than accidental.

The existing .github/harness/SqlitePlayerGroupHarness.java covers six shared defaults, login case normalization, a custom-group override isolated to one account, rejection of another account's custom group, fallback after deleting a custom group, and account-deletion cascades. Extend it before the native cutover to cover typed position lookup, arbitrary-TID authorization, two accounts sharing a TID, team deletion, PID 0 exclusion, and assignment survival across roster replacement.


### Account team references: corrected target mapping

The complete Usuario constructor confirms that account/team identity is not represented by a single team ID:

- tid: the user's main club, serializer field 3 (zero-based).
- tid_nt: the national-team ID, serializer field 4.
- def_tid: the currently selected/default team, serializer field 5. It can point to either tid or tid_nt; getDef_jornada() and getDef_equipo() use this distinction to select the matching club/national-team round and display name.
- equipo and equipo_nt are the corresponding stored display names; they are not identifiers.
- usuario_principal is the TEST account's parent login relationship, represented by parent_user_id in the current staged schema.

Consequently, the native app_user mapping must include separate nullable club_tid, national_team_tid and default_team_tid fields (or equivalent names), plus the two display-name fields if they remain user-controlled/persisted. A single team_id column would lose the distinction and break national-team selection. Validate that default_team_tid is either club_tid or national_team_tid when both are known, while preserving null/legacy cases and any existing behavior for special accounts.

This also refines the player-group authorization rule: custom groups belong to an app_user identity, but group assignments are scoped to the user's club team TID, not def_tid and not tid_nt. Two principal accounts may share the same club_tid, so the same shared assignment is visible to both while their custom overrides remain isolated. The DAO must authorize the supplied TID against the account's club_tid (and any explicitly supported delegated/shared-account rule); it must not authorize against the currently selected team or national-team ID.

The account's update-round fields (jornada and jornada_nt) are likewise distinct and selected according to def_tid. They must not be collapsed into a single current_round value in the relational model.


### User and training normalization: field-level audit

The current implementation is not yet a normalized account model. app_user still stores the entire positional Usuario serializer in serialized_data; user_training stores one comma-delimited payload per round; user_property_extension stores keys not recognized by the importer. These are transitional structures, not acceptable runtime storage for the final cutover.

#### Account scalar fields

The positional Usuario constructor and serializar() define the current canonical field order. The native account row must map each recognized field to a typed column and retain the existing semantics:

- Identity/authentication: login, password, login_sokker. Keep login as the stable app_user identity; do not create a second user_id when a placeholder account row is enriched. Password remains a credential and must not be exposed in diagnostics or migration logs.
- Team identity and presentation: tid (club_tid), tid_nt (national_team_tid), def_tid (default_team_tid), equipo, equipo_nt.
- Update state: jornada and jornada_nt, intentos_fallidos, ntdb, locale, countryID, recibir_ntdb.
- Training/calculation factors: factor_edad, factor_edad_rapidez, factor_habilidad, factor_talento, factor_residual, factor_formacion, and the seven skill factors rapidez/tecnica/pases/porteria/defensa/creacion/anotacion.
- Skill-sum configuration: all 28 sumskills values (seven skills for each of GK/DEF/MID/ATT).
- Display preferences: numeros, numero_decimales, mostrar_salario, mostrar_experiencia, mostrar_disciplina_tactica, mostrar_trabajo_en_equipo, mostrar_altura, mostrar_peso, mostrar_IMC, mostrar_banquillo, mostrar_suma_habilidades.
- Account metadata outside the positional serializer: notes, account_deletion_requested_at, user_type, parent_user_id and updated_at.

The obsolete automatic-update credential slots are intentionally purged by the existing importer. Preserve that security decision; do not migrate those retired secrets into typed columns or extensions. The parser currently tolerates older layouts with missing trailing fields and initializes historical defaults. The native importer must use the same compatibility rules and record malformed input as a migration diagnostic rather than silently substituting unrelated values.

The serialized account's trailing unknown fields are currently preserved by UsuarioBO.conservar_valores_usuario_desconocidos when an account is saved. Once the positional payload is removed, retain these unknown tokens in an ordered account-import extension structure (scoped by user_id and ordinal), until their meaning is known. Do not flatten them into unordered key/value properties because their order is significant.

#### Training configuration by round

A user can have four independent formation training types per round. Before JORNADA_NUEVO_ENTRENO, the legacy row contains one training type plus a team demarcation; from the boundary onward it contains up to four formation-specific training types and the old demarcation slot is empty. The boundary must be applied exactly as the current code does (round_no < JORNADA_NUEVO_ENTRENO versus the new format).

Each round also stores:
- the main coach's skill vector (serialized by Jugador.serializar_entrenador, not a player roster record);
- assistant level and junior-coach level as nullable decimal values;
- any legacy demarcation applicable to the old format.

The target should be a typed user_training_round keyed by (user_id,round_no), with four nullable training-type columns, nullable demarcation, coach skill columns (or a normalized coach-value child row if that avoids duplicating the player skill schema), assistant_level and junior_level as DECIMAL-compatible numeric values. No serialized_data column remains in this table.

Unknown trailing tokens in a legacy training row must be retained in a per-round ordered extension table (user_id, round_no, ordinal, value) and included in migration diagnostics. Existing code only carries those tokens forward when the same round remains in a subsequent save; the relational importer must preserve them at initial import and the runtime save must not erase them merely because the model does not understand them.

A round is a valid training configuration even if formation 0 has no type. The union of all four formation maps determines which rounds exist; do not derive rounds from formation 0 alone. Also audit rounds where only coach/assistant/junior values exist: the current preparation method builds the round set from the four training-type maps, so confirm whether such rows are valid production data before changing that behavior.

#### Scout relationships

Scouts are not a field on the account serializer. UsuarioBO.cargar_scouts reads a global NTDB properties map: key=owner login, value=comma-separated logins being scouted. It also derives the inverse scout_de map by scanning all entries and only exposes accounts with a non-null national-team TID. This is a many-to-many account relationship, not user-owned arbitrary metadata.

The target is a relational account_scout relation with owner_user_id and scouted_user_id (unique pair), with normalized logins resolved to app_user IDs. Preserve the direction exactly: A's NTDB value lists the users A scouts; inverse scout_de for B lists owners whose list contains B. Keep the current lazy-load behavior if needed, but load from this relation rather than a global NTDB properties file. Import must resolve scout logins against the account identities present at import time, using the same login normalization as the application. If a scout login has no exact match after that normalization, discard that reference; do not persist unresolved names, create placeholder accounts, emit diagnostics, or fail the import. Only resolved pairs become relational edges. Account deletion must remove both outgoing and incoming edges without deleting the other account.

The existing NTDB sending/receiving servlet is disabled; that does not remove the in-app scout relationships or the need to preserve them.

#### Account write and placeholder semantics

UserDAO.saveWithinTransaction currently replaces every user_training row and every user_property_extension row on each save. UsuarioBO.preparar_guardado preserves opaque account tokens from the previous serialized payload and opaque per-round tokens from the previous round payload. The native implementation must preserve the same information under typed writes, using the previous persisted opaque-extension rows as the merge source. A save of a partially populated Usuario object must not clear fields it did not load.

Group operations can create an app_user placeholder before account import has supplied serialized account data. This row is an identity anchor for custom player groups. Enrichment must update that same user_id, and account list/count must continue excluding incomplete placeholders. A TEST user is a separate account identity linked to exactly one principal account; it has its own training rows and must not inherit the principal's training configuration.

#### Atomicity and round-trip requirements

The final account cutover must load and save the account row, training rounds, ordered opaque extensions, scout edges and deletion metadata in one transaction where those values are changed together. Required tests include:
- old and current account serializer layouts, including optional fields and unknown trailing tokens;
- pre/post training-format boundary, nullable values, each of four formations and coach/assistant/junior values;
- preservation of unknown per-round trailing tokens after load -> edit one known value -> save -> reload;
- two principal accounts sharing a club TID, with distinct national-team/default-team IDs;
- TEST account parent relationship and independent training;
- scout outgoing/incoming relationships, silently skipped unmatched scout logins, and deletion cleanup;
- placeholder identity enrichment without changing user_id or losing custom groups;
- account deletion request timestamp and updated_at behavior.

No DDL or DAO cutover should begin until the account-field mapping and the opaque extension round-trip harness are implemented together; otherwise a partial native schema would simply add a second persistence format beside the existing serialized one.


### Player fields outside the legacy CSV: runtime ownership audit

The player model contains fields that are not part of `Jugador.serializar(true)`. They must not be silently omitted from the relational cutover, but neither should every Java field become a database column. Their actual lifecycle is:

| Field | Observed behavior | Persistence decision |
|---|---|---|
| `usuario` | Runtime reference to the account whose player dataset is being loaded. | Resolve from the owning account at read time; do not duplicate an account payload on every player. |
| `usuario2` | The player serializer stores only the other account's login (with a leading `-` marker). The constructor resolves it through `UsuarioBO.leer_usuario(login,false)`. It is used as the training configuration owner for test players and, conditionally, for transferred players. | Model as an explicit nullable account reference on the player/ownership relation. Resolve to `app_user.user_id`; do not retain only a login string in the runtime schema. |
| `jornada_traspaso` | `getUsuario_jornada()` selects `usuario2` when the snapshot's round is before this boundary. The field is nullable and is not written by `serializar(true)`. No assignment site was found in the current source branch. | Must be a nullable typed value on the player ownership/training-source relation. Never infer it from the player round, the other account login, or the date of a roster refresh. Existing records cannot recover it from the current CSV alone. |
| `equipo` | Set by Asistente loading from the selected account's current team name; also refreshed from the player profile in unrelated profile flows. It is not in the player CSV. | Treat as display/runtime context unless a separate durable business rule is demonstrated. Do not store it in the canonical player row by default. |
| `icono` | Set by lineup/formation presentation logic (e.g. starter/substitute markers). | Derived presentation value; do not persist. |
| `edicion` | Assigned by FactorX season/edition processing and consumed by FactorX workflows. | Belongs to the FactorX dataset/edition model, not the Asistente team-player row. Keep its persistence in the FactorX scope. |
| `talento_min`, `talento_max` | Recomputed by `calcular_talento2()` from training history. | Derived values; calculate after the relevant history is loaded. Do not persist as canonical player attributes. |
| `puntos`, `total_entrenamientos2` | Training/projection calculation state. | Derived/transient; do not persist. |
| `login_duenyo` | Explicitly transient and used for messaging. | Never persist. |
| `juvenil` | A juvenile-history object associated to a senior player by Asistente loading, currently matched by name in the relevant flow. | Keep as a relation/projection assembled from junior history; do not nest a serialized juvenile inside the player row. |
| `campos_extra_serializacion` | Retains unrecognized legacy CSV tail tokens. | Import diagnostics only, as specified above; never runtime persistence. |

#### Transfer training ownership is a separate domain relation

The current source has partial transfer-aware selection and account-level consent, but not a complete persisted transfer implementation:

1. The serialized player metadata stores `usuario2` as a login, so a former account can be resolved when that legacy metadata exists.
2. `Jugador.getUsuario_jornada()` selects the former account only for a real player (PID > 0), when `jornada_traspaso` is known, the snapshot round is strictly earlier, and both accounts have opted in. Test players (PID <= 0) continue to use `usuario2` independently of transfer consent.
3. `jornada_traspaso` is not serialized and still has no automatic discovery/assignment source. Its setter now propagates the boundary, together with `usuario2`, through the entire `original` snapshot chain, including when history is attached after the player is constructed. This makes the resolver work on historical snapshots rather than only on the latest player object.
4. The bilateral account preference is persisted in the SQLite account-extension key `training.former_club_sharing`, defaults to false, and is deliberately excluded from the positional `Usuario` serializer. Missing preference data denies sharing.
5. Historical training calculations now resolve the source account per snapshot. This includes old/new training type and formation settings, coach and assistant levels, residual/formation factors, age and skill factors, talent normalization, and graph coloring. A history spanning a transfer must not apply the destination club's factors to the origin club's snapshots.

The final schema must represent the training source independently of the player's current team identity. A suitable normalized relation should identify at least the player identity, source account, effective-from round (the transfer boundary), and verified transfer provenance. The round comparison must preserve the agreed semantics: when both accounts opt in, rounds before the transfer boundary use the origin account's training configuration; the boundary round and later use the destination account. If either account opts out, all rounds resolve to the destination account. The source account's training rows remain independently owned and must never be copied into the destination account.

The consent storage and runtime gate now exist. Discovery of new transfers is still pending an authoritative Sokker JSON contract and exact date-to-round mapping. The runtime now stores any verified `jornada_traspaso` in the separate SQLite `player_transfer_provenance` relation, keyed by destination team and player, and restores it on full-list, summary and single-player reads. Player snapshot writes update that relation in the same SQLite transaction; ordinary writes without transfer metadata do not erase it. The previous-owner login remains in the legacy player record until the typed owner relation is implemented. Existing legacy CSV data can supply the former login where present, but cannot supply the missing transfer boundary or prove that a specific roster arrival was a transfer from that account. Such records must remain unresolved until an authoritative Sokker JSON response and an exact date-to-round mapping establish the boundary.

Required transfer regression cases:
- a test player (PID <= 0) continues to use its test user's training configuration;
- a transferred player uses the origin account for every snapshot round strictly before the boundary;
- the boundary round and later use the destination account;
- changing the origin account's training later does not rewrite/copy that training into the destination account;
- no origin account or consent reference is inferred from a matching team ID alone;
- when transfer discovery is implemented, a missing/deleted origin account or unresolved boundary must remain explicitly unresolved with a retryable diagnostic; until then, training-source resolution must use only the destination account.

This audit is a prerequisite to the typed player DAO. It intentionally does not add DDL: the transfer relation and its consent provenance must be specified before schema versioning or a runtime cutover.


### Junior entity field lifecycle

The current `Juvenil` source confirms that the persisted junior payload is deliberately smaller than the inherited `Jugador` model:

- Canonical per-snapshot values are `round_no, age, level, weeks`.
- The first record additionally owns `name` and `field_player`; older snapshots inherit those values.
- `nivel_min` and `nivel_max` are recalculated by `calcular_niveles()` from the ordered level history and are not serialized.
- `m` and `n` are the linear-regression coefficients returned by `AsistenteBO.regresion_lineal()` during that same calculation; they are not serialized.
- The inherited `talento` is a presentation result derived from `m`, `num_jornadas` and the account's decimal preference.
- The junior history chain is recursively serialized in the same legacy document; its order must become ordered `junior_history` rows, not nested payload text.
- The junior model inherits many senior-player fields that are not part of the junior serializer. Do not create junior columns for those inherited defaults unless a separate junior workflow demonstrably assigns and persists them.

Therefore the typed junior model should store the junior-specific values plus the shared identity/context required by the roster relation, and recompute level bounds/regression/talent after loading the ordered history. Tests must compare these derived values before and after a full legacy-import -> relational-load conversion, including histories with one observation (where talent remains unavailable) and histories with repeated levels.
### Transfer lookup state and retry behavior (historical development note)

During a roster refresh, transfer provenance is looked up only for player IDs absent from the previously stored current roster. A per-player API or payload failure no longer aborts the roster update. The failed `(destination_tid,pid)` is stored in `player_transfer_lookup_pending` with its last-attempt timestamp and error text.

On later refreshes, pending PIDs are removed from the known-player skip set and queried again even though they are already present in the roster. A failed lookup is marked PENDING and suppresses older transfer metadata from current-player reads until a retry succeeds. A successful lookup with no incoming transfer records a separate NONE state; current reads then hide older transfer boundaries without deleting the historical episodes. A confirmed transfer clears NONE and writes the new episode. Removing a player from both current and archived player datasets also removes its pending lookup.

The `TransferLookupRetryHarness` verifies pending-marker persistence and cleanup. `TransferProvenanceHistoryPersistenceHarness` also verifies that NONE/PENDING states suppress stale current metadata while preserving historical episodes and that a later confirmed transfer can restore the correct current boundary. This does not replace production-data verification of the Sokker endpoint or transfer-round boundary.

### Former-club training sharing: functional contract

The transfer-training feature is opt-in and requires consent on both sides. One account preference controls participation in this exchange:
- The former-club account explicitly permits sharing training configurations for **all** players who leave its club.
- The destination account must also have the preference enabled to benefit from another account's shared former-club training.
- The preference is disabled by default for existing and new accounts. A missing preference is false.
- Turning it off immediately stops both publishing and consuming shared former-club training. It does not delete a player's own training history or the source account's training records.

The former-club history resolver is now invoked by full-roster reads, single-player detail reads and the roster refresh path. It recursively attaches seller-owned snapshots as a read-only in-memory chain, applying the bilateral consent check independently at every ownership edge and respecting repeated club tenures. These snapshots are not copied into the destination's persisted player record. Batch reads log a broken/unavailable seller history and continue; a single-player detail read reports a player whose former-owner metadata has no transfer boundary.

The setting belongs to the account, not the team-player row. It must be persisted as a typed account preference in the final native account model. Until that cutover, store it in the existing account extension/property mechanism without changing the positional Usuario serializer. The settings UI must clearly describe both effects (sharing with others and using training shared by others), and all five language bundles must contain the same key set.

#### Discovering a transfer during a roster refresh

Only players absent from the previously stored current roster are candidates for transfer discovery. For each candidate:
1. Query Sokker's authoritative player transfer history using the current JSON API (do not revive the obsolete XML transfer scraper).
2. Identify the transfer event that brought the player into the currently refreshed club. Do not assume the first event in the response is newest; select by event date/round and verify its destination team ID matches the current club.
3. Resolve the event's origin team ID to an existing Sokker Asistente principal account by its club TID. Never infer an account from a matching national-team TID, display name, login resemblance, or a test account.
4. Resolve the transfer date to the exact Sokker training round using an authoritative Sokker calendar/round mapping. Do not approximate with a fixed number of days per round or use the current round as a substitute.
5. Record the origin account and the transfer boundary as separate provenance on the player/ownership relation. The origin account's training applies only to snapshot rounds strictly before the boundary; the destination account applies on the boundary and afterwards.

If any of the transfer event, origin account, or exact round is unavailable, leave the transfer provenance unresolved and use only the destination account. Never infer consent from account existence or from usuario2.

The lookup must not run for every player on every refresh. It is needed only when a PID first appears in the destination roster (and may be retried later only for explicitly unresolved provenance). API failures must not abort or partially commit the roster refresh; keep the player import atomic and record a retryable diagnostic.

#### Authorization at training-source resolution

Before loading any training configuration from an origin account, enforce both preferences:
- origin account sharing preference = true;
- destination/current account receiving preference = true.

The common `Jugador.getUsuario_jornada()` selection now enforces this check for every caller that uses the player's training owner (calculations, history rendering and graph generation). Every snapshot in the history chain carries the same former-account reference and transfer boundary, while its own round determines which account supplies the training configuration and calculation factors. If either side opts out, the selected owner is the destination account for all rounds; the transfer metadata itself is retained. The current account's preference is refreshed from its SQLite extension once per authenticated HTTP request using a lightweight single-property query; a failed refresh denies sharing for that request. The former account is loaded from SQLite when the player snapshot chain is reconstructed. Therefore a change made in another session takes effect on the next request; any future cross-request player/history cache must preserve this refresh/invalidation rule.

usuario2 remains necessary for test players (PID <= 0), whose auxiliary account is not a former club. Test-player behavior must remain independent of this transfer-sharing consent rule.

#### Required regression coverage

- New roster player with a verified transfer into the current club and a known former club account.
- Latest/selected transfer event is chosen by date and destination TID, not response order.
- No previous roster match means lookup; existing player means no repeated lookup.
- Missing transfer event, unknown former club account, missing round mapping, and API failure all fail closed.
- Origin opt-out blocks sharing; destination opt-out blocks consuming; both enabled permits the pre-transfer source.
- Disabling either preference after initial discovery immediately blocks access.
- Pre-boundary snapshots use origin training and origin calculation factors; boundary and later snapshots use destination training and factors.
- Old-format and new-format training calculations use the former club's own training type, formation, coach, assistant, residual/formation factors and skill/age normalization before the boundary.
- Every historical snapshot receives the same transfer boundary and former-account reference.
- Test players continue using their auxiliary account independently of both preferences.
- Origin training remains owned by the origin account and is never copied into destination training rows.


## Historical design note: relational IP penalty storage

The Asistente and SETE login handlers now use `LoginIpPenaltyDAO` and the `login_ip_penalty(ip,penalty,updated_at)` table instead of reading and rewriting `IPs.properties`.

- Asistente login failures still add 1; other Asistente Sokker authentication failures still add 4.
- SETE authentication failures still add 4 and the existing lock threshold remains 8.
- The daily 08:00 maintenance path still subtracts exactly one from each positive counter and deletes counters reaching zero.
- The administrator's `LimpiarIPs` action clears the table.
- Increments are atomic SQL upserts, so concurrent servlet requests cannot overwrite each other's read/modify/write updates.

The `LoginIpPenaltyHarness` covers increments, persistence across DAO instances, daily decay, zero-row cleanup, administrative clearing and invalid IP input. This change migrates the live penalty read/write paths; the legacy `IPs.properties` source is no longer consulted at runtime. If a deployment still has nonzero values in that file at cutover, they require a one-time import before enabling the new code; the existing migration pipeline's generic property import is the source for that operation.


## Historical design note: relational scout relationships

The `NTDB.properties` scout list is now imported into `user_scout_owner` and `user_scout`:
- `user_scout_owner` preserves the distinction between an account that has never configured scouts and one that explicitly saved an empty list.
- `user_scout` stores resolved owner/scout account edges and their original list order.
- Legacy owner/scout logins are resolved against principal accounts already imported into `app_user`. Unmatched names are ignored as specified; no placeholder accounts are created.
- `UsuarioBO.cargar_scouts` reads outgoing and incoming edges from SQLite. The incoming list still filters owners to accounts with a national-team TID.
- `ActualizarConfiguracion` replaces an owner's list only when the national-team form actually submitted the field. Saving a club configuration still leaves scout settings unchanged.
- Account deletion queries incoming owners from the relation and removes both outgoing and incoming edges. Foreign-key cascades provide a second cleanup guarantee.
- The one-time import runs after principal account migration. The original `NTDB.properties` file is retained and is no longer updated by runtime scout operations.

`UserScoutHarness` covers import of resolved and unresolved logins, case normalization, order, duplicate removal, empty-vs-unconfigured lists, import idempotence, and deletion of both relationship directions. `AccountDeletionHarness` now verifies that account deletion cleans relational edges while leaving the legacy NTDB source bytes unchanged.


## Historical design note: relational training rounds

Training history is stored in `user_training_round` and ordered `user_training_extension` rows. New databases create only the final relational schema; there is no intermediate SQLite `user_training` table migration. Runtime writes never persist comma-delimited training payloads.

The relational round stores the four formation-specific training types, the legacy demarcation slot, the eight main-coach skills, assistant and junior levels, format metadata, and whether the legacy `*` sentinel was present. Coach skill values are stored as integers; assistant/junior levels retain their exact decimal text to avoid SQLite numeric-affinity rounding or scale loss. A malformed coach vector is retained in a dedicated fallback field rather than discarded. Unknown trailing tokens are stored by ordinal, including empty tokens.

`UserDAO.load` reconstructs the in-memory training payload from typed rows for the existing `UsuarioBO` boundary. There is no fallback to an old serialized SQLite table or staging rows; unsupported intermediate SQLite schemas are rejected. `UserDAO.saveWithinTransaction` writes only typed tables.

The `SqliteUserRoundTripHarness` verifies pre/post format rows, all four training types, coach vectors, nullable/decimal levels, ordered unknown fields, conversion of pre-existing SQLite serialized rows, and that the legacy staging table is empty after migration. Source `.properties` files remain unchanged.


## Historical design note: relational account fields

`app_user_account` now stores each known `Usuario` field in a named column, with `app_user` retaining identity, account type, parent relationship, notes, deletion request and activity timestamp. Future positional fields are held in ordinal `app_user_account_extension` rows. The account field codec preserves the original field count and sentinel, keeps empty unknown fields, and clears the two retired automatic-update credential slots.

New databases do not create `app_user.serialized_data`, and no SQLite upgrade path for that development-only column is retained. Existing production .properties accounts are parsed once by `UserDAO.migrateLegacy` into named fields and ordered extensions. Account reads, saves, list/count operations, parent-account resolution and scout relationship validation use `app_user_account`; the old positional string is reconstructed only in memory for the current `Usuario` constructor/serializer boundary.

`SqliteUserRoundTripHarness` checks the full known-field mapping, retired secret removal, unknown trailing values (including empty values), import from legacy `.properties`, upgrade from an old SQLite `serialized_data` column, and removal of that column. `AccountDeletionHarness` also simulates the old schema when validating test-user migration.

A normal `UsuarioBO.preparar_guardado` now appends ordered account extension values from the previously persisted account after the current model's known fields. It also includes every previously stored training round in the save set, even when a round contains only opaque extension tokens and therefore populates none of the current `Usuario` maps. The round-trip harness exercises both cases through the real BO save path.

## Current implementation status (2026-12-12)

- The active migration branch is feature/sqlite-native-relational-completion; main has not been modified or merged.
- The final schema is built directly. Development-only intermediate SQLite schemas are rejected; there is no serialized_data runtime fallback or backfill path.
- UserDAO, TeamPlayerDAO, FactorxDAO, GrupoJugadorDAO, LoginIpPenaltyDAO, ApplicationUrlDAO and UserScoutDAO own their corresponding runtime data. The generic properties store rejects account files, player files and typed catalogues; it remains only for unclassified auxiliary documents and their retained import data.
- The original .properties files are not deleted or rewritten. Source-retirement APIs have been removed. Two immutable sqlite-migration-backup.zip archives are created before import, one in each data root.
- Activation and restart both verify backup archives, source inventory, source hashes, per-file import manifests, foreign keys and SQLite integrity. Missing, changed, newly added or unclassified source documents prevent activation.
- CI covers Java 8 compilation, WAR packaging and the persistence/transfer/history/backup/Factor X/account/IP/URL/scout harnesses. Passing CI is necessary but does not replace production-data validation.

### Remaining production gate

The application cannot detect a source file that was already missing before the first inventory was taken. Before production cutover, compare the generated inventory against the real production directory and the existing operational backup, confirm the excluded iberica.properties decision, and take an independent full backup. Then run the import in a maintenance window and validate login, players, juniors, training, historical snapshots, transfer provenance, backups, Factor X and a full restart. Do not activate or merge until that production check is complete.
