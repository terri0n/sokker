# Reglas de trabajo y seguridad

Estas reglas son obligatorias para cualquier tarea realizada sobre Sokker Asistente.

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
2. Consultar el índice de `docs/` y el documento especializado del subsistema.
3. Contrastar la documentación con el código y con el inventario productivo confirmado; no asumir que el DDL del inicializador describe exactamente producción.
4. Hacer cambios mínimos y relacionados con la tarea.
5. Verificar comportamiento, persistencia, compatibilidad y regresiones; no dar por terminado un cambio solo porque compile.
6. Actualizar la documentación cuando cambie una responsabilidad, un flujo o una decisión de diseño.

## Git

- **Rama por defecto de trabajo: `feature/sqlite-client-sync-full-migration`.** Todas las tareas de desarrollo deben comenzar y continuar en esta rama, salvo que el usuario indique expresamente otra.
- No trabajar en `main`, cambiar de rama ni fusionar ramas salvo orden expresa del usuario.
- No ejecutar CI en cambios de diseño.
