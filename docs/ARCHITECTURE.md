# Arquitectura y mapa del código

## Estructura principal

| Área | Ruta |
|---|---|
| Entidades | `sokker/src/com/formulamanager/sokker/entity/` |
| Lógica de negocio | `sokker/src/com/formulamanager/sokker/bo/` |
| DAOs tradicionales | `sokker/src/com/formulamanager/sokker/dao/` |
| Persistencia SQLite | `sokker/src/com/formulamanager/sokker/persistence/` |
| Integración y utilidades Sokker | `sokker/src/com/formulamanager/sokker/auxiliares/` |
| Acciones web | `sokker/src/com/formulamanager/sokker/acciones/` |
| Servlets | `sokker/src/com/formulamanager/sokker/servlets/` |
| JSP | `sokker/WebContent/jsp/` |
| Idiomas | `sokker/src/com/formulamanager/sokker/idiomas/` |
| Harnesses | `.github/harness/` |
| Android | `android/SokkerAsistente/` |

## Entidades críticas

### Jugador
Archivo: `sokker/src/com/formulamanager/sokker/entity/Jugador.java`.

Modelo del jugador y su evolución. Antes de cambiarlo, revisar conversiones en `TeamPlayerRecord` y `TeamPlayerDAO`, y los usos en `AsistenteDAO` y `AsistenteBO`.

- `demarcacion`: etiqueta de agrupación/clasificación del Asistente.
- `demarcacion_entrenamiento`: posición de entrenamiento de Sokker. No son intercambiables.
- `grupoId`: identificador persistido del grupo del Asistente; puede apuntar a un grupo predeterminado o personalizado. No sustituye a `demarcacion_entrenamiento`.
- En altas manuales desde `/asistente/grabar`, el grupo seleccionado explícitamente en el formulario tiene prioridad y se valida contra los grupos accesibles del equipo. Solo las altas antiguas sin `groupId` recurren a la posición de entrenamiento de Sokker como fallback. En las altas detectadas durante una sincronización automática (`AsistenteBO.actualizar_equipo()` y `NtdbBO.actualizar_jugador_local()`), la posición de entrenamiento sigue inicializando el grupo predeterminado. Las actualizaciones conservan el valor existente. La persistencia valida y copia `grupoId` tal cual, sin inferirlo desde snapshots ni desde la posición de entrenamiento.
- `getEdad()`: edad del estado del jugador.
- `getEdadEntrenamiento()`: edad correspondiente al entrenamiento realizado; relevante al crear el snapshot de la semana recién terminada.

### Usuario
Archivo: `sokker/src/com/formulamanager/sokker/entity/Usuario.java`.

Modelo crítico de cuenta, club, jornadas, configuración de entrenamiento, preferencias y compartición. Preservar todos los datos al modificar persistencia y verificar round-trip.

## Lógica de negocio

- `bo/AsistenteBO.java`: coordinación de carga y actualización del equipo, entrenamiento y jornadas.
- `bo/JugadorBO.java`: operaciones de jugadores.
- `bo/UsuarioBO.java`: operaciones de usuarios.
- `bo/EquipoBO.java`: equipo y entrenamiento.

En la tabla principal, los indicadores de POP cercano usan una proyección SQLite específica: por habilidad se leen únicamente jornadas completadas desde el nivel actual (o superior) y una jornada anterior con nivel inferior como límite técnico. El cálculo en `Jugador` se detiene en ese límite, sin acumularlo ni incorporar jornadas más antiguas. La consulta se limita al TID del equipo actual y no incorpora históricos de clubes vendedores. El cálculo de puntos y factores permanece en `Jugador`, usando la configuración de entrenamiento del usuario sin duplicar fórmulas en SQL. La vista de entrenamiento detallada conserva su histórico completo.
- `bo/GrupoBO.java`: agrupación de jugadores.
- `bo/FactorxBO.java` y `FactorxJugadorBO.java`: Factor X.
- `bo/NtdbBO.java`: NTDB.

Los DAOs tradicionales y los DAOs SQLite no son intercambiables sin revisar el flujo de lectura/escritura. La importación inicial desde ficheros se ha retirado: el runtime trabaja sobre las bases SQLite existentes.

## Persistencia

Ver [DATABASE.md](DATABASE.md) para inventario y modelo de datos.

Puntos de entrada:
- `SqlitePersistence.configure()`: valida el esquema v8 existente y activa las bases; no ejecuta migraciones ni reparaciones.
- `SqlitePersistence.initialize()`: operación explícita de inicialización/actualización de esquemas; no forma parte del arranque normal.
- `AsistenteUpdateDAO.saveTyped()`: guardado atómico de los conjuntos del equipo.
- `TeamPlayerDAO`: persistencia tipada de jugadores/juveniles e históricos.
- `UserDAO`: usuarios, cuentas y configuración.

La regla de autorización previa para cualquier cambio de BD está en [WORKING_RULES.md](WORKING_RULES.md).

### Arranque de SQLite

El listener de Tomcat delega la inicialización de `SqlitePersistence.configure()` en `auxiliares/ApplicationTaskManager.java` (`ApplicationTaskManager`). `configure()` valida el esquema v8 y la identidad de Asistente, y también la versión e identidad del esquema de Factor X; después activa las dos bases. No ejecuta migraciones ni reparaciones de datos. Si el esquema no es v8, el arranque falla de forma segura y requiere una actualización explícita fuera del arranque. Las migraciones permanecen en `SqlitePersistence.initialize()`, operación explícita que no se invoca desde el listener. Solo cuando la activación termina correctamente se programan las tareas diarias para las 08:00 de la hora local del servidor. Las operaciones externas de producción (backups, actualización de Factor X y sincronización de seleccionadores) están deshabilitadas por defecto. Solo se habilitan cuando el proceso Tomcat declara `-Dsokker.environment=production` o la variable de entorno `SOKKER_ENVIRONMENT=production`; una instancia local no debe configurar ese indicador. El gestor mantiene un ejecutor acotado para trabajos en segundo plano y un planificador independiente; también recibe las actualizaciones de bots y la actualización de la caché de `/api/current`. No se deben crear hilos de aplicación directamente: los trabajos deben registrarse en este gestor para que el cierre pueda rechazarlos, interrumpirlos y esperar su terminación.

`SqliteStartupFilter` devuelve HTTP 503 mientras SQLite no esté activado; durante la inicialización muestra una página que se actualiza automáticamente. Si la inicialización falla, las peticiones permanecen bloqueadas y el error queda registrado en el log de Tomcat. Al descargar el contexto, el gestor detiene primero el planificador y los trabajos activos. Solo cuando todos terminan se limpian las referencias de persistencia y se desregistra el driver JDBC de SQLite. `SqliteDatabase` registra el driver de forma idempotente para permitir una nueva inicialización en el mismo classloader. Las peticiones HTTP de Sokker tienen un timeout para limitar cuánto puede prolongarse una tarea durante el apagado.

## Integración con Sokker

- Transporte HTTP/API: `sokker/src/com/formulamanager/sokker/auxiliares/SokkerApiHttp.java`.
- Navegación, sesión y compatibilidad heredada: `.../auxiliares/Navegador.java`.
- Adaptadores XML heredados: clases `Sokker*Xml*` y `SokkerXmlCompat.java`.
- Documentación oficial actual: https://sokker.org/api/doc.

Preferir los endpoints JSON actuales cuando exista una API moderna para la operación. Comprobar estructura, nombres, tipos, nulls, campos opcionales y listas vacías. La jornada actual se obtiene mediante el endpoint moderno correspondiente (`/api/current`). En las lecturas de jugadores, el PID del recurso `/api/player/{pid}` es el solicitado en la URL y no se sustituye por un `id` redundante del cuerpo JSON. Cuando la consulta está acotada a una plantilla de club (`/api/player?filter[team]=T`) o al entrenamiento del club autenticado (`/api/training/players`), el TID del club se toma del filtro o de la cuenta, no de `info.team.id`. En cualquier dataset, el TID del club del jugador (`info.team.id`) es metadato opcional: si Sokker devuelve `null` o `0`, se conserva como desconocido y nunca se sustituye por el TID de la selección o del dataset. El TID del dataset es independiente y es el único identificador obligatorio para persistir el registro. Al consultar individualmente a un jugador que ya no está en la plantilla del club, el TID anterior solo se usa como fallback si Sokker devuelve 0/null; si devuelve un TID positivo, se conserva el nuevo club. No asumir equivalencia exacta entre JSON y XML. **Cuando una operación ya utiliza JSON, una respuesta no reconocida o incoherente debe provocar un error explícito: nunca se debe reintentar esa misma operación contra un endpoint XML obsoleto.** En particular:
- Entrenadores: `/api/trainer`. Los ocho valores individuales se toman de `info.skills.<skill>.value`. El esquema JSON `Skill` describe los valores de la API como niveles 1–17; el adaptador conserva directamente los niveles 1–16 en el modelo/XML histórico (sin restar uno) y limita el nivel 17 a 16, máximo representable por el modelo. El valor 0 se conserva como 0. La misma regla se aplica a `info.skills.coach.value`. `value` se valida independientemente en el rango 0–17 y `percent` en el rango 0–100; no se presupone ninguna correspondencia entre ambos campos porque Sokker no documenta una relación suficientemente precisa. `averagePercent` se valida únicamente dentro del rango 0–100; no se rechazan diferencias entre este agregado y los porcentajes individuales porque no se presupone una relación exacta no documentada. El campo XML histórico `skillCoach` se estima combinando `info.skills.coach.value` y la media de los ocho porcentajes dividida por 6,25; se calcula el punto medio de ambas estimaciones y se redondea al entero más próximo. Si `coach.value` no está disponible, se utiliza únicamente la media de los porcentajes. La especificación también define `TrainingReportData` con entrenadores históricos por semana, pero no lo referencia desde el esquema de respuesta de ningún endpoint: `GET /training` devuelve `TrainingsCollection` (solo `players`) y `/training/{playerId}/report` devuelve informes de jugadores. Por tanto, no se debe usar ese tipo aislado como si existiera un endpoint histórico accesible ni reconstruir snapshots pasados a partir del entrenador actual.
- Corrección histórica de entrenadores: durante la primera actualización repetida de un club en la misma jornada (`def_jornada == jornada_actual`), `UsuarioBO.preparar_guardado` corrige una sola vez la jornada histórica inmediatamente anterior. La jornada actual se vuelve a cargar desde `/api/trainer` y no se incrementa. La corrección suma 1 a las ocho habilidades del entrenador principal (máximo 16), al nivel medio de asistentes (máximo 16.25) y al nivel del entrenador de juveniles (máximo 16.5); los ceros de asistentes/juveniles se conservan como ausencia de entrenador. El marcador `training.trainer_history_level_repair_v1` se guarda en `user_property_extension` dentro de la misma transacción que el equipo, sin cambios de esquema. Se conservan los campos desconocidos y los payloads de entrenador opacos; los vectores reconocidos de ocho valores se corrigen también en su representación fallback.

- Juveniles: únicamente `/api/junior`; nunca se consulta `/api/news`. El campo `formation` (`field`/`gk`) se conserva al importar y se traduce al booleano histórico `jugador_campo`. Si Sokker devuelve `null` (habilidades ocultas), el booleano histórico no puede representar ese estado y se usa `false`. La lista completa permite detectar las bajas, que se archivan sin una segunda consulta XML.
- Partidos: `/api/team/{teamId}/match` y `/api/match/{matchId}/report`; el informe aporta la demarcación, el dorsal de alineación y los minutos exactos de cada jugador. La actualización del entrenamiento consulta los partidos de una única ventana de jornadas, desde la última jornada actualizada hasta la actual, con `filter[week]` y `filter[limit]=100`. No pagina: el volumen pendiente esperado es inferior a 100 y, si `total` supera ese límite, falla explícitamente para no omitir partidos. Las colecciones generales de noticias y otros listados sí deben recorrer `total` mediante `filter[limit]` y `filter[offset]` cuando no exista un límite funcional conocido.
- Ligas por ID: `/api/league/{leagueId}`.
- Autenticación de la sesión XML: `POST /start.php?session=xml` responde `OK` o `FAILED errorno=N`. La documentación actual de Sokker define `1` (bad password), `3` (user has no team), `4` (user is banned) y `5` (user is bankrupt). Estos códigos pertenecen a la autenticación XML y no deben interpretarse como equivalentes a los códigos numéricos de `/api/auth/login`.
- Los errores de transporte y respuestas HTTP de Sokker se trasladan al usuario mediante el mensaje flash, conservando status y cuerpo de error acotado; los errores internos siguen identificándose por su tipo y detalle. Nunca mostrar ni registrar credenciales.

Los adaptadores pueden construir internamente el XML mínimo que aún consumen los algoritmos históricos, pero no solicitan XML a Sokker. Si no pueden reconstruirlo con datos JSON válidos, deben lanzar una excepción. No deben usar el XML antiguo como mecanismo de recuperación. La búsqueda de liga por país/división/número de `LigaBO.obtener_equipos_liga` (`/xml/league-{country}-{division}-{number}.xml`) sigue siendo una operación XML directa independiente, no una recuperación de una consulta JSON; aún requiere una migración específica antes de poder retirarla.

## Diagnóstico y logs

El registro de excepciones del Asistente se centraliza en
`auxiliares/SERVLET_ASISTENTE.log_exception(context, throwable)`. El fichero
`asistente-logs/__EXCEPTIONS.log` agrupa errores equivalentes por tipo, mensaje
normalizado y primer frame de código (clase, método y línea). Una repetición actualiza
la fecha de última aparición y el contador de ocurrencias, sin duplicar la traza.
También mantiene los TIDs afectados cuando el fallo es de equipo o los PIDs únicos
cuando es de jugador. El campo `Affected` cuenta entidades distintas; `Occurrences`
cuenta apariciones, por lo que no son necesariamente iguales.

El método recorre el fichero al registrar cada excepción, migra al formato agrupado
las entradas históricas que puede reconocer y conserva las entradas antiguas que no
puede interpretar. La escritura se realiza mediante fichero temporal y sustitución
atómica, sincronizada dentro de la JVM. El contexto debe identificar la operación y,
cuando esté disponible, el TID/PID o el usuario. Los mensajes se limitan a 2.000
caracteres, se normalizan los saltos de línea y se redactan credenciales; se conservan
los frames y la cadena de causas.

No registrar respuestas XML/JSON completas en los logs de diagnóstico. Para errores
HTTP se conserva el status y el cuerpo de error acotado; nunca registrar credenciales,
cookies ni tokens. Los errores de las peticiones web y de las tareas programadas
deben pasar por el método central en lugar de guardar únicamente `e.toString()`
o imprimir la excepción solo en la consola.

## Web

- Servlet principal: `sokker/src/com/formulamanager/sokker/servlets/Servlet.java`.
- Administración BD: `.../servlets/AdminDatabaseServlet.java`.
- Acciones del asistente: `sokker/src/com/formulamanager/sokker/acciones/asistente/`.
- JSP principal: `sokker/WebContent/jsp/asistente/`.
- Juveniles: `sokker/WebContent/jsp/juniors/`.
- Factor X: `sokker/WebContent/jsp/factorx/`.

## Internacionalización

Recursos: `sokker/src/com/formulamanager/sokker/idiomas/ApplicationResources_*.properties`.

Al modificar traducciones, revisar Java, JSP y todos los idiomas disponibles, mantener las mismas claves y comprobar codificación/caracteres especiales. Para eslovaco, revisar también `ntdb_menu.jsp` cuando la funcionalidad lo implique.

## Pruebas y harnesses

Los harnesses están en `.github/harness/`. Localizar por dominio; entre los más relevantes:
- Persistencia/round-trip: `JugadorPersistenceContractHarness.java`.
- POP cercano: `NearPopTrainingHistoryHarness.java` (verifica el límite de dos snapshots semanales del listado).
- Los resúmenes de plantilla cargan únicamente los dos últimos snapshots semanales del jugador: el actual y el anterior, suficientes para mostrar los niveles y los cambios de la última semana. No se precarga histórico por habilidad ni se calcula talento/POP en el listado. El histórico completo se carga bajo demanda al solicitar la proyección de habilidades.
- Jugadores e identidad SQLite: `TeamPlayerRelationalHarness.java`, `TeamPlayerIdentityMigrationHarness.java`, `TeamPlayerRecordDatasetHarness.java`.
- Actualización/traspasos: `AsistenteUpdateAtomicityHarness.java`, `AsistenteTransferProvenanceHarness.java`, `FormerClubHistoryPersistenceHarness.java`.
- Edad/entrenamiento: `TrainingAgeBoundaryHarness.java`.
- API: `CurrentApiHarness.java`, `ApiTransportHarness.java`.
- Idiomas: `I18nParityHarness.java`.

Ejecutar harnesses con bases temporales. Nunca apuntarlos a la BD productiva.

La detección de seleccionadores nacionales usa `GET /api/teams` con `filter[type]=1` (senior) y `filter[type]=2` (U21), solicitando `fields=user`. No debe volver a depender de `/xml/team-<tid>.xml`; de este mapeo dependen `Usuario.tid_nt`, el cambio a la selección propia y el acceso de scouts a selecciones U21.

La resolución de seleccionadores por `/api/teams` habilita el mapeo interno de `tid_nt` para entrenadores y scouts. No reactiva la publicación hacia servicios NTDB externos: `NtdbBO.enviar_jugadores` sigue sin implementación y el endpoint antiguo de envío responde 410. Son flujos distintos.


## Registro de excepciones

Los servlets registran los fallos capturados en `asistente-logs/__EXCEPTIONS.log`, un directorio hermano del directorio de datos configurado, separado de las bases SQLite. Las entradas equivalentes se agrupan por tipo y mensaje de la causa raíz y por su primera línea de código; se conservan primera/última aparición, contador, traza y los identificadores afectados.

Los contextos de equipo acumulan TIDs y los de jugador acumulan PIDs. Si una misma firma aparece en ambos ámbitos, se conservan ambos conjuntos y el grupo se marca como `MIXED`; nunca se descartan identificadores anteriores. El lector mantiene entradas antiguas que no puede interpretar y convierte las trazas antiguas reconocibles al formato agrupado.

El registro cubre los errores capturados por `doGet`, `doPost` y los manejadores específicos de endpoints. No sustituye al log de Tomcat: errores producidos fuera del ciclo de esos servlets (por ejemplo, durante el renderizado de una JSP no incluido en un manejador) pueden seguir apareciendo únicamente en Tomcat.
