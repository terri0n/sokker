# Documentación técnica — Sokker Asistente

Este directorio es el punto de entrada para orientarse en el repositorio. Antes de modificar un subsistema, consulta el documento correspondiente y después verifica siempre el código de la rama activa. La documentación facilita la navegación, pero no sustituye la inspección del código ni la comprobación de la BD real.

## Documentos

- [Reglas de trabajo y seguridad](WORKING_RULES.md): método de desarrollo y autorización obligatoria antes de modificar cualquier BD.
- [Despliegue seguro en Tomcat](TOMCAT_DEPLOYMENT.md): validación del WAR, sustitución atómica y diagnóstico de errores del conector HTTP.
- [Modelo e inventario de la base de datos](DATABASE.md): tablas productivas conocidas, modelo relacional y persistencia SQLite.
- [Arquitectura y mapa del código](ARCHITECTURE.md): ubicación de entidades, lógica de negocio, integración Sokker, JSP y pruebas.
- [Asistente — guía funcional](ASISTENTE.md): funcionalidades de la página principal y sus apartados relacionados.
- [SETE — guía funcional](SETE.md): editor de tácticas, login, edición, mezcla y guardado.
- [Factor X — guía funcional](FACTOR_X.md): rankings, ediciones, históricos y administración.

## Mapa rápido

### Persistencia y BD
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
- Backups: `.../persistence/SqliteBackupService.java`.
- Factor X: `.../persistence/FactorxDAO.java`.

### Dominio y negocio
- Jugador: `sokker/src/com/formulamanager/sokker/entity/Jugador.java`.
- Usuario: `.../entity/Usuario.java`.
- Coordinación principal: `.../bo/AsistenteBO.java`.
- Jugadores: `.../bo/JugadorBO.java`.
- Usuarios: `.../bo/UsuarioBO.java`.
- Equipo: `.../bo/EquipoBO.java`.

### Integración Sokker
- HTTP/API: `sokker/src/com/formulamanager/sokker/auxiliares/SokkerApiHttp.java`.
- Navegación/sesión/compatibilidad: `.../auxiliares/Navegador.java`.
- Contrato API oficial: https://sokker.org/api/doc

### Web
- Servlet principal: `sokker/src/com/formulamanager/sokker/servlets/Servlet.java`.
- Administración BD: `.../servlets/AdminDatabaseServlet.java`.
- Diagnóstico SQLite de solo lectura (solo administradores): `.../servlets/SqliteDiagnosticServlet.java`, URL `/admin/sqlite-diagnostic`.
- Acciones: `sokker/src/com/formulamanager/sokker/acciones/`.
- JSP: `sokker/WebContent/jsp/`.

### Idiomas y pruebas
- Recursos: `sokker/src/com/formulamanager/sokker/idiomas/ApplicationResources_*.properties`.
- Harnesses: `.github/harness/`.
- Android: `android/SokkerAsistente/`.

## Reglas que siempre deben respetarse

1. Leer [WORKING_RULES.md](WORKING_RULES.md) antes de cualquier cambio con impacto en persistencia.
2. **No modificar ninguna BD sin consultar primero al usuario y recibir autorización explícita.**
3. La rama acordada es `feature/sqlite-client-sync-full-migration`; no trabajar en `main` ni fusionar sin orden expresa.
4. Jugadores y juveniles comparten tablas relacionales y snapshots; `record_type` solo clasifica el registro y no forma parte de su clave de identidad. No asumir tablas junior independientes.
5. No reescribir snapshots de jornadas cerradas durante actualizaciones ordinarias.
6. Mantener compatibilidad e integridad de `Jugador`, `Usuario` y propiedades desconocidas.

Cuando cambie una responsabilidad o una decisión de diseño, actualiza el documento especializado y este índice si cambian las rutas de navegación.
