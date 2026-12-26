# Modelo e inventario de la base de datos

## Regla de seguridad

La autorización obligatoria para cualquier cambio de BD está definida en [WORKING_RULES.md](WORKING_RULES.md). No ejecutar DDL, migraciones, escrituras ni reparaciones sobre una BD sin consultar antes al usuario y recibir autorización explícita para la operación concreta.

## Archivos de referencia

- `sokker/src/com/formulamanager/sokker/persistence/SqliteDatabase.java`: definición de esquemas de inicialización.
- `.../persistence/SqlitePersistence.java`: configuración, inicialización de esquemas nuevos y activación SQLite; no importa ficheros.
- `.../persistence/TeamPlayerIdentityMigration.java`: migración v2 → v3 in-place de la identidad de jugadores y limpieza current-over-history, sin copia de la BD.
- `.../persistence/TeamPlayerAgeRepairMigration.java`: migración v3 → v4 que corrige una sola vez las edades de la jornada 1221 y avanza el marcador en la misma transacción.
- `.../persistence/PlayerGroupTeamMigration.java`: migración v4 → v5 que convierte grupos y asignaciones de usuario a equipo en una única transacción.
- `.../persistence/TeamPlayerDAO.java`: jugadores, juveniles, históricos, snapshots y transferencias.
- `.../persistence/TeamPlayerRecord.java`: modelo tipado y conversión de registros.
- `.../persistence/AsistenteUpdateDAO.java`: actualización atómica de los datos del equipo.
- `.../persistence/UserDAO.java`: usuarios, cuentas y entrenamiento.
- `.../persistence/SqliteBackupService.java`: backups ZIP comprimidos en streaming directamente a fragmentos, sin snapshot SQLite sin comprimir ni ZIP temporal completo.

## Inventario productivo confirmado por el usuario

El usuario facilitó este inventario de tablas productivas el 17-12-2026:

```text
app_user
app_user_account
app_user_account_extension
application_url
legacy_import_manifest
legacy_properties_entry
legacy_properties_file
login_ip_penalty
migration_marker
player_group
player_group_assignment
player_transfer_lookup_none
player_transfer_lookup_pending
player_transfer_provenance
schema_identity
schema_version
team_player_document
team_player_extension
team_player_relational
team_player_snapshot
team_player_snapshot_extension
user_property_extension
user_scout
user_scout_owner
user_training_extension
user_training_round
```

Tamaños comunicados: `team_player_relational` aproximadamente 80 MB; `team_player_snapshot` aproximadamente 878 MB.

Este inventario describe el esquema v5 anterior a la migración. La migración v5 → v6 elimina `player_group_assignment` después de trasladar todas sus asignaciones a `team_player_relational.assistant_group_id`; por tanto, no debe esperarse esa tabla en una instalación ya migrada a v6.

Este inventario es información aportada por el usuario, no una lectura directa de la BD productiva. Si se obtiene un inventario más reciente, actualizar este documento indicando su fecha y procedencia.

## Modelo común de jugadores y juveniles

No existen tablas físicas separadas para juveniles en la BD productiva confirmada. Jugadores y juveniles comparten:

- `team_player_relational`: datos relacionales principales.
- `team_player_snapshot`: snapshots por jornada.
- `team_player_snapshot_extension`: extensiones de snapshot.
- `team_player_extension`: extensiones del registro principal.
- `team_player_document`: trazabilidad del documento de origen.

El campo `record_type` distingue:
- `PLAYER`
- `PLAYER_HISTORY`
- `JUVENILE`
- `JUVENILE_HISTORY`

Los juveniles almacenan `junior_level` y `junior_weeks` dentro de los snapshots comunes, no en una tabla junior separada.

`assistant_group_id` es una clasificación exclusiva de jugadores del primer equipo. En registros `JUVENILE` y `JUVENILE_HISTORY` permanece `NULL` y no se valida contra `player_group`.

### Identidad y promoción

- Jugador y juvenil son identidades independientes.
- Al promocionar un juvenil al primer equipo Sokker le asigna un PID nuevo.
- No trasladar ni fusionar registros `JUVENILE` y `PLAYER` por PID.
- Los cambios entre actual e histórico solo corresponden a `PLAYER ↔ PLAYER_HISTORY` o `JUVENILE ↔ JUVENILE_HISTORY`.
- El usuario ha establecido que cada PID se asocia a un único jugador; no crear históricos duplicados para un PID.
- La identidad persistida de un jugador depende del dataset y del PID, nunca de un usuario de Sokker Asistente. Varios usuarios pueden enlazar el mismo equipo/selección y compartir sus registros. `Jugador.usuario` es contexto de ejecución para cálculos y presentación, no una relación de propiedad ni un requisito para insertar o guardar el jugador.
- El `tid` de `team_player_relational` identifica el dataset y es obligatorio. `player_tid` conserva, cuando está disponible, el club actual de Sokker del jugador; es metadato opcional y se almacena como `0` cuando es desconocido. Nunca se debe inferir `player_tid` a partir del TID del dataset.
- Cuando un jugador vuelve a un equipo/selección y existe como `PLAYER_HISTORY` en ese mismo dataset, se recupera ese histórico y se reclasifica como `PLAYER`. La coincidencia se busca exclusivamente por `(tid,pid)`; el mismo PID en otro TID (por ejemplo, club y NT) es otra identidad de persistencia y nunca se fusiona.
- La reactivación mueve conjuntamente el registro principal, sus snapshots y sus extensiones de snapshot dentro de la transacción. Antes de reemplazar un conjunto completo, la capa de negocio fusiona la cadena histórica con el estado entrante, conserva las anotaciones del Asistente y no inventa jornadas para el intervalo pasado fuera del equipo. Las extensiones de documento son metadatos del conjunto, no del jugador, y no se trasladan por PID.

### Claves de snapshots

En instalaciones nuevas, el DDL v5 usa `(tid, pid, snapshot_round)` como clave del registro principal y no incluye `record_type` en las claves de snapshots. `record_type` es una clasificación mutable, no una dimensión de identidad. En instalaciones v2 actualizadas, las claves físicas anteriores se conservan para evitar reconstruir tablas grandes y sus claves foráneas; los triggers garantizan la misma unicidad lógica sin espacio adicional para índices. No confundir:
- `snapshot_round`: edición/versión del conjunto de snapshots.
- `round_no`: jornada de Sokker representada por el snapshot.

La migración v2 → v3 no crea copias, no reconstruye las tablas grandes ni añade índices: elimina únicamente la fila histórica cuando coexiste con la fila actual del mismo PID y añade triggers que impiden duplicar una identidad entre tipos. Las claves físicas antiguas se conservan para no reconstruir las tablas ni romper sus claves foráneas; la identidad lógica queda protegida por los triggers. La actualización de versión se hace dentro de la misma transacción. La tabla temporal que identifica duplicados usa `temp_store=MEMORY`; solo queda el rollback journal normal de SQLite mientras dura la transacción, no una copia de la base de datos. Si quedan colisiones entre datasets distintos o existe la tabla retirada `team_player_record_visibility`, aborta sin completar la migración. Verificar siempre el DDL y las consultas actuales antes de tocar claves o relaciones.

## Tablas productivas: responsabilidades conocidas

| Tabla | Responsabilidad |
|---|---|
| `app_user` | Datos principales de usuario. |
| `app_user_account` | Cuentas Sokker y datos de equipo/TID. |
| `app_user_account_extension` | Campos adicionales de cuenta. |
| `user_training_round` | Configuración de entrenamiento por jornada. |
| `user_training_extension` | Extensiones de entrenamiento. |
| `user_property_extension` | Propiedades adicionales de usuario. |
| `user_scout` | Scouts. |
| `user_scout_owner` | Relación de propiedad de scouts. |
| `team_player_relational` | Jugadores y juveniles tipados por `record_type`. |
| `team_player_snapshot` | Snapshots de jugadores y juveniles. |
| `team_player_snapshot_extension` | Extensiones de snapshots. |
| `team_player_extension` | Extensiones de registros principales. |
| `team_player_document` | Metadatos del documento asociado a cada conjunto de jugadores/juveniles. |
| `player_transfer_provenance` | Procedencia de traspasos. |
| `player_transfer_lookup_pending` | Consultas de procedencia pendientes. |
| `player_transfer_lookup_none` | Consultas sin resultado aplicable. |
| `player_group` | Grupos de jugadores. |
| `player_group_assignment` | Asignación de jugadores a grupos en v5; retirada en v6 tras migrar sus datos a `team_player_relational.assistant_group_id`. |
| `legacy_import_manifest` | Metadatos residuales de la importación inicial; retirados en v7. |
| `legacy_properties_file` | Documentos genéricos de propiedades almacenados en SQLite y usados por el runtime. |
| `legacy_properties_entry` | Claves/valores de esos documentos genéricos. |
| `migration_marker` | Marcadores residuales de la importación inicial; retirados en v7. |
| `schema_identity` | Identidad del esquema. |
| `schema_version` | Versión del esquema. |
| `application_url` | Catálogo de URLs de la aplicación. |
| `login_ip_penalty` | Penalizaciones/contadores de login por IP. |

Las responsabilidades son una guía funcional; para columnas, índices, constraints y tipos hay que inspeccionar la definición vigente y, cuando sea posible, el esquema real de la BD objetivo.

## Discrepancias conocidas del código

El DDL v7 no crea `team_junior_snapshot`: la información juvenil se almacena en `team_player_snapshot`. La migración v6 → v7 comprueba que los registros de la tabla auxiliar, si existe, estén representados antes de retirarla.

La tabla antigua `team_player_record_visibility` tampoco aparece en el inventario productivo comunicado. La migración v6 → v7 solo la retira si existe y está vacía; nunca recrearla ni tratarla como fuente de estado funcional.

Estas discrepancias se documentan para guiar la revisión. **No autorizan a cambiar el DDL ni a ejecutar operaciones de BD.**

## Renombrado de cuenta durante el registro

Cuando se registra un nuevo login de Sokker Asistente para un equipo que ya tiene una cuenta,
el servidor primero autentica las credenciales de Sokker y obtiene el TID mediante `/api/current`.
Solo después busca la cuenta real más reciente asociada a ese `club_tid`.

La cuenta existente se renombra actualizando únicamente `app_user.login` y su versión
`updated_at`, dentro de una transacción que comprueba el TID, la versión leída y que el login
de destino no exista. No se crea una identidad nueva ni se elimina la anterior: se conserva
el mismo `user_id`, por lo que permanecen enlazados los datos de cuenta, extensiones,
entrenamiento, propiedades, scouts y relaciones por clave foránea.

Si el login de destino ya existe, si la cuenta origen ha cambiado desde que se leyó o si ya
no corresponde al TID autenticado, el renombrado aborta. La actualización completa del equipo
y de las credenciales se confirma primero bajo el login anterior; solo después se renombra la
cuenta usando su versión recién guardada. Así, si falla la actualización del equipo, el login
anterior sigue siendo válido, y el renombrado no reescribe los datos de cuenta ni puede
sobrescribir una actualización concurrente.

## Reparación administrativa de la última jornada

La acción `/asistente/revertir_ultima_jornada_equipo` está reservada a administradores y toma el conjunto de datos activo desde `Usuario.def_tid`. Esto permite distinguir el equipo personal de la selección nacional.

La reparación:
- crea y verifica un backup comprimido antes de abrir la transacción; los fragmentos se conservan hasta que el envío del backup se confirma correctamente;
- identifica cuentas reales cuyo `app_user_account.default_tid` coincide con el `def_tid` seleccionado;
- elimina únicamente los snapshots de la jornada global máxima en `team_player_snapshot` con `snapshot_round=0`, junto con sus extensiones y, si existe, la tabla auxiliar juvenil;
- si el `def_tid` es el equipo personal, elimina la configuración y extensiones de entrenamiento de esa jornada para las cuentas afectadas; al reparar una selección nacional conserva intacta la configuración de entrenamiento del club;
- retrocede el marcador de jornada de cada cuenta sin adelantar cuentas que ya estuvieran retrasadas;
- ejecuta las escrituras dentro de una transacción y revierte todo ante cualquier inconsistencia.

No elimina registros principales de jugadores/juveniles, históricos anteriores, snapshots de otras generaciones ni datos de otro `tid`. Las cuentas de prueba no participan. La acción requiere confirmación POST, comprobación de permisos de administrador en servidor y una jornada esperada enviada desde la pantalla. Esa jornada se compara con la última jornada real antes y dentro de la transacción, por lo que un doble envío o una pantalla desactualizada no puede borrar una segunda jornada.

## Reparación de edad en jornada 1221

La migración v3 → v4 ejecuta `TeamPlayerAgeRepair` una sola vez. Solo examina snapshots activos (`snapshot_round=0`) de la jornada 1221. Para cada equipo/PID busca una edad única en la jornada 1220, sin depender de `record_type`; si la edad de 1221 es exactamente una unidad mayor, la restaura a la de 1220. No modifica otras jornadas ni generaciones de backup. Si no existe comparación o hay edades distintas en 1220, no cambia ese jugador.

La corrección de datos y el avance de `schema_version`/ `schema_identity` a v4 se realizan en una única transacción. Si falla la reparación, se revierte también el cambio de versión y el siguiente arranque puede reintentarla. Una vez alcanzada v4, los arranques posteriores no vuelven a ejecutar el UPDATE.

Al reconstruir un jugador desde `TeamPlayerRecord`, las edades efectivas de sus snapshots históricos modernos se calculan en memoria a partir de la jornada y edad del snapshot más reciente (`AsistenteBO.calcular_edad_jornada`). El valor de edad leído de SQLite se conserva por separado y `fromEntity` vuelve a guardar ese valor original. Así, el cálculo del entrenamiento reproduce la edad con la que se completó cada semana sin modificar snapshots cerrados ni perder información en un round-trip.

## Grupos de jugadores por equipo (esquema v8)

- Los grupos predeterminados mantienen `tid IS NULL` y son globales.
- Los grupos personalizados tienen un `tid` y son visibles para todas las cuentas que acceden a ese equipo.
- La única asignación efectiva del Asistente se almacena en `team_player_relational.assistant_group_id`. El identificador se conserva en los registros actuales, históricos y snapshots de respaldo del jugador; no depende de la cuenta que lo consulta. Todas las filas `(tid,pid)` del mismo jugador comparten el mismo identificador.
- `assistant_demarcation` o `legacy_demarcation` (según la variante del esquema v5/v6) son columnas residuales y no sustituyen la asignación explícita. La migración v5 → v6 conserva `player_group_assignment` por `(tid,pid)`; cuando no existe asignación explícita utiliza `OTRA`. Nunca deduce el grupo del Asistente a partir de `training_position`, que pertenece a Sokker. La migración v6 → v7 elimina la columna residual; el runtime no la lee ni la escribe.
- En v6 y v7 no existe `player_group_assignment`: la asignación está en el propio registro relacional del jugador.
- En v8, `player_group` incorpora siete ponderaciones `sumskill_*` (rapidez, técnica, pases, portería, defensa, creación y anotación), inicializadas a 100. La migración v7 → v8 añade estas columnas sin reconstruir las tablas grandes ni modificar jugadores o snapshots.
- Un trigger impide que un registro de equipo use un grupo personalizado perteneciente a otro equipo. Al eliminar un grupo personalizado, sus jugadores se reasignan al grupo predeterminado `OTRA`; no se infiere una asignación desde la posición de entrenamiento ni desde una demarcación histórica.
- La migración v4 → v5 conserva su selección de cuenta por equipo: `club_round` descendente y, después, fecha UTC de `app_user.updated_at` descendente; los empates exactos se resuelven aleatoriamente una sola vez durante esa migración.
- La migración v5 → v6 copia a cada fila relacional la asignación explícita anterior cuando existe, relacionándola siempre por `(tid,pid)`. Si no existe, utiliza `OTRA`; nunca infiere la demarcación del Asistente a partir de la posición de entrenamiento de Sokker ni del contenido de `assistant_demarcation`/`legacy_demarcation`. No modifica las habilidades ni los snapshots históricos.
- La migración v6 → v7 valida que cada jugador tenga un único grupo válido, elimina la columna legacy de demarcación y retira las tablas residuales `legacy_import_manifest` y `migration_marker`. También elimina `team_junior_snapshot` solo si todos sus datos están representados en `team_player_snapshot`, y `team_player_record_visibility` solo si está vacía. Si detecta datos juveniles únicos o visibilidad residual, aborta la migración completa.
- Ambas migraciones son transaccionales y se ejecutan ordenadamente durante el arranque: una base v5 pasa por v6 y después v7. Los snapshots de habilidades no se reescriben durante estos pasos.
- Los jugadores nuevos reciben inicialmente, en `AsistenteBO.actualizar_equipo()`, `NtdbBO.actualizar_jugador_local()` o el alta desde `/asistente/grabar`, el grupo predeterminado correspondiente a su posición de entrenamiento de Sokker (o `OTRA` si no hay una posición válida). Es una inicialización de negocio que solo se ejecuta para PID realmente nuevos; los jugadores existentes y los que regresan del histórico conservan su `grupoId`. Los juveniles nuevos reciben explícitamente `OTRA`.
- `TeamPlayerDAO` no deduce, recupera ni asigna grupos: exige un `assistant_group_id` explícito y valida que el grupo sea global o pertenezca al dataset. `GrupoJugadorDAO.obtenerAsignaciones()` tampoco sustituye valores `NULL` por `OTRA`; una asignación ausente o inválida provoca un error de lectura.

## Migración y preservación de datos

Las importaciones iniciales desde `.properties` se han retirado. Los ficheros antiguos ya no se recorren ni se importan al arrancar. `legacy_properties_file` y `legacy_properties_entry` mantienen únicamente documentos genéricos que la aplicación sigue leyendo/escribiendo dentro de SQLite. La persistencia de usuarios, jugadores y entrenamiento es relacional. Al cambiar persistencia:
- preservar campos conocidos y desconocidos;
- revisar extensiones y claves no modeladas;
- comprobar round-trip cuando aplique;
- revisar atomicidad y claves foráneas;
- no alterar snapshots cerrados en actualizaciones normales;
- no ejecutar reparaciones ni migraciones sobre producción sin autorización explícita.
