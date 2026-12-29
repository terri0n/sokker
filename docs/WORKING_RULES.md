# Reglas de trabajo y seguridad

Estas reglas son obligatorias para cualquier tarea realizada sobre Sokker Asistente.

## Documentación del proyecto

Toda la documentación del proyecto se encuentra en el directorio `docs/`. Este documento es el punto de entrada: reúne las reglas de trabajo, el índice de documentación y un mapa rápido del código. No existe un índice separado.

Antes de modificar un subsistema:

1. Consulta el documento especializado indicado en el índice siguiente.
2. Contrasta la documentación con el código de la rama activa.
3. Recuerda que la documentación orienta, pero no sustituye la inspección del código ni la comprobación de la BD real.

### Documentos

- [Despliegue seguro en Tomcat](TOMCAT_DEPLOYMENT.md): validación del WAR, sustitución atómica y diagnóstico de errores del conector HTTP.
- [Modelo e inventario de la base de datos](DATABASE.md): tablas productivas conocidas, modelo relacional y persistencia SQLite.
- [Arquitectura y mapa del código](ARCHITECTURE.md): ubicación de entidades, lógica de negocio, integración Sokker, JSP y pruebas.
- [Asistente — guía funcional](ASISTENTE.md): funcionalidades de la página principal y sus apartados relacionados.
- [SETE — guía funcional](SETE.md): editor de tácticas, login, edición, mezcla y guardado.
- [Factor X — guía funcional](FACTOR_X.md): rankings, ediciones, históricos y administración.
- [Persistencia SQLite nativa](sqlite-native-persistence.md): contrato, comportamiento y limitaciones de la persistencia y los backups SQLite.

Las guías funcionales describen qué hace cada funcionalidad, sus reglas de negocio y por qué existen los comportamientos no evidentes. No deben duplicar detalles de implementación que puedan consultarse en el código. Deben mantenerse en inglés.

Cuando cambie una responsabilidad, una regla de negocio o una decisión de diseño, actualiza el documento especializado correspondiente. Si se añade, elimina o cambia la organización de un documento, actualiza también esta sección.

### Mapa rápido del código

#### Persistencia y BD

- DDL e inicialización: `sokker/src/com/formulamanager/sokker/persistence/SqliteDatabase.java`.
- Configuración y activación SQLite: `.../persistence/SqlitePersistence.java` (sin importaciones iniciales).
- Identidad de jugadores y limpieza de duplicados: `.../persistence/TeamPlayerIdentityMigration.java` (migración in-place, sin copia).
- Corrección de edades prematuras en jornada 1221: `.../persistence/TeamPlayerAgeRepair.java`.
- Grupos de jugadores por equipo: migraciones versionadas explícitas en `.../persistence/PlayerGroupTeamMigration.java` (v4 → v5), `.../persistence/PlayerGroupAssignmentMigration.java` (v5 → v6), `.../persistence/AssistantGroupSchemaMigration.java` (v6 → v7) y `.../persistence/PlayerGroupSumskillsMigration.java` (v7 → v8). No se ejecutan durante el arranque normal: `SqlitePersistence.configure()` solo acepta y activa el esquema v8; las actualizaciones quedan reservadas a `SqlitePersistence.initialize()`.
- Backups SQLite comprimidos y enviados por fragmentos en streaming: `.../persistence/SqliteBackupService.java` y `.../bo/AsistenteBO.java`; contrato y limitaciones en `sqlite-native-persistence.md`.
- Jugadores, juveniles e históricos: `.../persistence/TeamPlayerDAO.java`, `TeamPlayerRecord.java`.
- Actualización atómica del equipo: `.../persistence/AsistenteUpdateDAO.java`.
- Usuarios/cuentas: `.../persistence/UserDAO.java`, `UserAccountCodec.java`.
- Entrenamiento: `.../persistence/UserTrainingRoundCodec.java`; corrección histórica de niveles de entrenadores, de una sola ejecución por cuenta: `.../persistence/TrainerHistoryRepair.java`.
- Scouts: `.../persistence/UserScoutDAO.java`.
- Factor X: `.../persistence/FactorxDAO.java`.

#### Dominio y negocio

- Jugador: `sokker/src/com/formulamanager/sokker/entity/Jugador.java`.
- Usuario: `.../entity/Usuario.java`.
- Coordinación principal: `.../bo/AsistenteBO.java`.
- Jugadores: `.../bo/JugadorBO.java`.
- Usuarios: `.../bo/UsuarioBO.java`.
- Equipo: `.../bo/EquipoBO.java`.

#### Integración Sokker

- HTTP/API: `sokker/src/com/formulamanager/sokker/auxiliares/SokkerApiHttp.java`.
- Navegación/sesión/compatibilidad: `.../auxiliares/Navegador.java`.
- Contrato API oficial: https://sokker.org/api/doc

#### Web

- Servlet principal: `sokker/src/com/formulamanager/sokker/servlets/Servlet.java`.
- Administración BD: `.../servlets/AdminDatabaseServlet.java`.
- Diagnóstico SQLite de solo lectura (solo administradores): `.../servlets/SqliteDiagnosticServlet.java`, URL `/admin/sqlite-diagnostic`.
- Acciones: `sokker/src/com/formulamanager/sokker/acciones/`.
- JSP: `sokker/WebContent/jsp/`.

#### Idiomas y pruebas

- Recursos: `sokker/src/com/formulamanager/sokker/idiomas/ApplicationResources_*.properties`.
- Harnesses: `.github/harness/`.
- Android: `android/SokkerAsistente/`.

## Autorización previa para cambios en bases de datos

**Nunca modificar una base de datos sin consultar antes al usuario y obtener su autorización explícita para el cambio concreto.**

Esta regla se aplica tanto a bases de datos productivas como a las de desarrollo cuando la operación pueda cambiar su estructura o sus datos. Incluye, entre otras:

- DDL: `CREATE`, `ALTER`, `DROP`, `TRUNCATE`.
- Crear, eliminar o modificar tablas, columnas, índices, claves, restricciones y triggers.
- Ejecutar migraciones, scripts de actualización o reparaciones de esquema.
- Cambios automáticos de esquema al arrancar la aplicación.
- Operaciones DML que inserten, actualicen o eliminen datos existentes, especialmente en producción.
- Herramientas, harnesses o utilidades que puedan apuntar accidentalmente a una base real.

Antes de proponer o ejecutar una operación de este tipo:

1. Inspeccionar el esquema y el flujo de código afectados.
2. Explicar al usuario qué se cambiaría, en qué tablas/objetos y por qué.
3. Explicar los riesgos, impacto, compatibilidad y estrategia de reversión/backup.
4. Esperar autorización explícita para esa operación concreta.

**No interpretar un “sigue”, una petición genérica de arreglar un error o el permiso para modificar código como autorización para alterar la BD.** Si no hay autorización, limitarse a analizar, documentar o modificar código que no ejecute la operación prohibida; si incluso el cambio de código puede provocar una modificación automática en una BD existente, detenerse y consultarlo.

La compilación correcta o el éxito de un harness no demuestran que una modificación de BD sea segura.

## Reglas de persistencia

- La integridad de los datos tiene prioridad sobre la limpieza del código.
- Antes de modificar persistencia, revisar el esquema real conocido, las consultas, claves foráneas, transacciones y clases dependientes.
- No eliminar claves o propiedades desconocidas al cargar y guardar datos.
- Para cambios de serialización/importación, comprobar el round-trip cuando aplique.
- No reescribir snapshots de jornadas cerradas durante actualizaciones normales.
- No ejecutar reparaciones de datos históricos sin autorización explícita.

## Entidades críticas

- `Jugador` y `Usuario` requieren especial cuidado; conservar todos sus datos y extensiones.
- Jugadores y juveniles son identidades independientes. Al promocionar un juvenil al primer equipo recibe un PID nuevo.
- Las demarcaciones de Sokker Asistente no deben confundirse con la posición de entrenamiento de Sokker.

## Método de desarrollo

1. Inspeccionar primero el código actual y sus dependencias.
2. Consultar la documentación especializada descrita en la sección «Documentación del proyecto».
3. Contrastar la documentación con el código y con el inventario productivo confirmado; no asumir que el DDL del inicializador describe exactamente producción.
4. Hacer cambios mínimos y relacionados con la tarea.
5. Verificar comportamiento, persistencia, compatibilidad y regresiones; no dar por terminado un cambio solo porque compile.
6. Actualizar la documentación cuando cambie una responsabilidad, un flujo o una decisión de diseño.

## Git

- **Rama por defecto de trabajo: `feature/sqlite-client-sync-full-migration`.** Todas las tareas de desarrollo deben comenzar y continuar en esta rama, salvo que el usuario indique expresamente otra.
- No trabajar en `main`, cambiar de rama ni fusionar ramas salvo orden expresa del usuario.
- No ejecutar CI en cambios de diseño.
