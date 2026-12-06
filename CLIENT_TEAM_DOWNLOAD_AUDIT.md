# Auditoría: descarga de datos del equipo desde el cliente

Rama: `feature/client-team-download`  
Base: `feature/sqlite-client-sync-full-migration`

## Objetivo y restricciones

- El navegador debe descargar de Sokker los datos imprescindibles y enviarlos al servidor en un único paquete.
- Prioridad absoluta: velocidad y mínimo número de peticiones.
- No introducir reintentos automáticos, endpoints alternativos, fallback al descargador servidor ni dobles mecanismos.
- Si falla una petición o la validación, abortar antes de modificar SQLite.
- El servidor conserva la lógica de negocio, combinación de históricos y persistencia transaccional.
- No confiar en equipo, usuario ni jornada declarados por el cliente: se contrastan con sesión y datos autenticados.

## Flujo actual auditado

### Equipo normal

1. `AsistenteDAO.obtener_entrenamiento`: `GET /api/training/players`; procesa `general` y `advanced`.
2. Para cada jugador devuelto por entrenamiento, `obtener_estado_venta` hace `GET /api/player/{pid}` porque el informe de entrenamiento no incluye `transfer.deadline.date`.
3. Si el usuario es Plus, `obtener_entrenamientos_pasados` hace `GET /api/training/{pid}/report?filter[limit]={num_jornadas}` por jugador.
4. `EquipoBO.obtener_datos_equipo`: `GET /api/team/{tid}` y `GET /api/training/formations`.
5. Se precarga `/xml/trainers.xml`; después `AsistenteBO.leer_entrenadores` vuelve a leerla desde la caché del WebClient.
6. Se precarga `/xml/juniors.xml`; después `AsistenteBO.obtener_juveniles` la vuelve a leer desde la caché del WebClient.
7. Por cada juvenil, `AsistenteDAO.obtener_juvenil` hace `GET /api/junior/{pid}/graph`.
8. Si el usuario no es Plus, `AsistenteBO.obtener_entrenamiento` descarga `/xml/matches-team-{tid}.xml`, cada acta de partido terminado relevante `/xml/match-{mid}.xml`, y para ligas no reconocidas directamente `/xml/league-{leagueID}.xml`. En equipos con jugadores internacionales también consulta calendarios/actas de las selecciones correspondientes.

### Selecciones

1. `AsistenteDAO.obtener_jugadores`: `GET /api/player?filter[limit]=200&filter[offset]=0&filter[team]={tid}`.
2. `AsistenteDAO.obtener_entrenamiento_avanzado`: `GET /api/training/players`.
3. Se consulta `/api/player/{pid}` para cada jugador del equipo (la ruta actual lo hace para completar la ficha).
4. Los informes pasados Plus, equipo, entrenadores/juveniles y gráficos siguen las rutas compartidas descritas arriba, según corresponda.

### Peticiones duplicadas identificadas

- `/api/current` se consulta en el flujo de login/actualización para obtener la jornada y vuelve a consultarse en `AsistenteDAO.es_plus`; en registro vuelve a consultarse para el equipo y más tarde para los datos de selección nacional.
- Las respuestas XML de entrenadores y juveniles se precargan en `EquipoBO.obtener_datos_equipo` y luego se vuelven a leer por las funciones que las procesan. La caché de HtmlUnit evita necesariamente otra petición HTTP, pero el contrato está duplicado y acoplado a WebClient.
- El cálculo de porcentaje de entrenamiento consulta la misma liga potencialmente varias veces durante el recorrido de actas; debe resolverse una vez por `leagueID` dentro del paquete.

## Contrato de descarga propuesto

El cliente construirá un único objeto de actualización a partir de las respuestas reales, con secciones solo para datos que consume el procesamiento Java:

- `current`: respuesta única de `/api/current` (jornada, equipo, Plus y selección).
- `team`: `/api/team/{tid}`.
- `trainingFormations`: solo equipos normales, `/api/training/formations`.
- `players`: datos actuales de jugadores; se debe resolver el contrato de origen antes de implementar (lista de equipo frente a `general/advanced` de entrenamiento). No asumir que entrenamiento contiene toda la plantilla.
- `trainingPlayers`: respuesta de `/api/training/players`, reutilizada para estado avanzado y datos de entrenamiento.
- `trainingReports`: solo usuarios Plus y solo jugadores/jornadas que la lógica histórica necesita.
- `matches`, `matchDetails`, `leagues`: solo para la ruta no-Plus y solo partidos terminados dentro del intervalo de actualización que afectan a jugadores de la plantilla.
- `trainers`, `juniors`: una lectura por recurso, mientras Sokker no ofrezca un JSON equivalente confirmado.
- `juniorGraphs`: solo gráficos de los juveniles que la lógica actual procesa.

Las peticiones independientes se ejecutarán en paralelo con concurrencia limitada y estable. Las dependientes (por ejemplo, actas tras conocer IDs de partidos) se ejecutarán en una segunda fase. No habrá reintentos ni consultas alternativas.

## Bloqueo previo a implementación: CORS y autenticación

La aplicación y `https://sokker.org` son orígenes distintos. No se ha podido comprobar desde este entorno la respuesta HTTP real de Sokker ni sus cabeceras CORS (el acceso de red directo no está disponible). La documentación de navegador confirma que `fetch` solo puede leer la respuesta si Sokker autoriza el origen; para cookies cross-origin también se requiere autorización explícita de credenciales y las políticas del navegador deben permitirlas.

No se debe escribir el descargador cliente suponiendo que CORS funciona. Antes de activar la migración se necesita una prueba real, desde una página servida por la aplicación y con sesión Sokker válida, de:
- `fetch("https://sokker.org/api/current", { credentials: "include" })`
- acceso al JSON y confirmación de que corresponde al usuario autenticado;
- una petición representativa de cada familia necesaria, incluidos endpoints XML si siguen siendo imprescindibles.

Si Sokker no autoriza CORS y credenciales, el requisito de descarga directa desde JavaScript no es viable sin cambiar la arquitectura o conseguir soporte CORS de Sokker. No se añadirá un proxy/fallback servidor oculto porque contradice el requisito.

## Fases de implementación

1. Resolver CORS/autenticación con prueba real. No avanzar a la descarga completa hasta que pase.
2. Definir DTO de paquete y validar completitud/identidad en el servidor.
3. Separar en Java los conversores de JSON/XML del transporte HtmlUnit. Los métodos de negocio reciben datos ya descargados.
4. Crear el descargador JavaScript con plan de peticiones, concurrencia limitada y una sola ejecución por recurso.
5. Crear endpoint POST autenticado. El endpoint valida tamaño, estructura, equipo de sesión, jornada y relaciones PID/TID.
6. Ejecutar la lógica actual de combinación de jugadores/juveniles e históricos y confirmar los cuatro conjuntos SQLite + usuario en la transacción existente.
7. Integrar primero actualización normal no-Plus, después Plus, registro y selecciones. No eliminar el camino actual hasta que cada ruta esté validada; no mantenerlo como fallback en el diseño final.
8. Comparar resultados antiguos/nuevos con el mismo usuario y jornada, y verificar que un paquete inválido/fallido deja intactos jugadores, históricos, juveniles y jornada.

## Riesgos de integridad que deben cerrarse

- Una lista vacía solo es válida si la respuesta original es válida y se ha demostrado que el endpoint representa una plantilla realmente vacía; error/JSON parcial nunca se convierte en lista vacía.
- No archivar jugadores o juveniles hasta haber recibido y validado todas las secciones requeridas.
- Mantener la protección de concurrencia existente: `expectedUserUpdatedAt` y snapshots iniciales de `PLAYER`, `PLAYER_HISTORY`, `JUVENILE` y `JUVENILE_HISTORY`.
- La descarga de informes históricos por jugador puede ser costosa; no se puede omitir para Plus sin demostrar que no cambia el histórico calculado.
- No inferir campos opcionales ausentes como cero o falso cuando su ausencia tenga significado distinto.


## Resultado de la prueba CORS (2026-12-06)

Prueba real ejecutada desde `http://localhost:8080`:

```
Access to fetch at 'https://sokker.org/api/current' from origin
'http://localhost:8080' has been blocked by CORS policy:
No 'Access-Control-Allow-Origin' header is present on the requested resource.
GET https://sokker.org/api/current net::ERR_FAILED 403 (Forbidden)
TypeError: Failed to fetch
```

Conclusión: el navegador no puede leer la API de Sokker desde el origen de la aplicación. El requisito de descargar desde JavaScript directamente de Sokker queda bloqueado por la política CORS del servidor remoto. No es corregible desde el cliente con `mode: no-cors`, cabeceras personalizadas ni opciones de `fetch`; una respuesta opaca no permite leer el JSON.

Decisión: detener la implementación de descarga directa en esta rama. No añadir proxy, endpoint puente ni fallback al descargador servidor, ya que incumplirían el requisito explícito de que el navegador descargue directamente y no existan mecanismos alternativos. La rama conserva únicamente la auditoría y esta evidencia. Para reabrir esta vía se necesita que Sokker habilite CORS para el origen de la aplicación y permita las credenciales necesarias, o que Sokker proporcione un mecanismo oficial equivalente.
