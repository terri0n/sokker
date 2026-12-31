# Despliegue seguro en Tomcat

## Incidencia: `zip END header not found`

Tomcat intentó desplegar `/var/lib/tomcat9/webapps/sokker.war` y el ZIP/JAR no tenía el directorio central final. Esto ocurre cuando el WAR está truncado, corrupto o Tomcat lo inspecciona mientras todavía se está copiando. No es un error de una clase Java ni se corrige dentro de la aplicación.

No copiar nunca el fichero directamente con nombre `sokker.war` dentro de `webapps`: Tomcat puede detectar el archivo antes de que termine la transferencia.

## Procedimiento recomendado

1. Construir el WAR y validar localmente que es legible:
   ```bash
   mvn -f sokker/pom.xml -DskipTests package
   unzip -t sokker/target/sokker-0.0.1-SNAPSHOT.war
   sha256sum sokker/target/sokker-0.0.1-SNAPSHOT.war
   ```
2. Transferirlo a un directorio temporal fuera de `webapps`, con un nombre que no termine en `.war`:
   ```bash
   scp sokker/target/sokker-0.0.1-SNAPSHOT.war usuario@servidor:/tmp/sokker.war.upload
   ```
3. En el servidor, comprobar tamaño/hash contra el origen y validar el archivo antes de tocar el despliegue:
   ```bash
   sha256sum /tmp/sokker.war.upload
   unzip -t /tmp/sokker.war.upload
   ```
4. Copiarlo a un nombre temporal dentro de `webapps` (no termina en `.war`), conservar propietario/permisos del despliegue actual y validarlo de nuevo:
   ```bash
   APP=/var/lib/tomcat9/webapps
   sudo install -m 0644 /tmp/sokker.war.upload "$APP/.sokker.war.new"
   sudo chown --reference="$APP/sokker.war" "$APP/.sokker.war.new"
   sudo unzip -t "$APP/.sokker.war.new"
   ```
5. Detener Tomcat, guardar el WAR y el directorio expandido anteriores, y sustituir el WAR mediante un rename en el mismo filesystem:
   ```bash
   APP=/var/lib/tomcat9/webapps
   TS=$(date +%Y%m%d-%H%M%S)
   sudo systemctl stop tomcat9
   sudo mv "$APP/sokker.war" "$APP/sokker.war.$TS.bak"
   if [ -d "$APP/sokker" ]; then sudo mv "$APP/sokker" "$APP/sokker.$TS.bak"; fi
   sudo mv "$APP/.sokker.war.new" "$APP/sokker.war"
   sudo systemctl start tomcat9
   ```
   El último `mv` es atómico porque origen y destino están en el mismo filesystem. Tomcat nunca ve un WAR parcialmente copiado.
6. Verificar el arranque y la aplicación:
   ```bash
   sudo systemctl is-active tomcat9
   sudo journalctl -u tomcat9 --since "10 minutes ago" --no-pager
   ```
   Confirmar también desde fuera que la URL HTTPS responde correctamente.

Si el arranque falla, detener Tomcat, retirar el WAR nuevo y restaurar el WAR y el directorio expandido `.bak` correspondientes antes de volver a arrancar. No borrar los backups hasta confirmar el despliegue.

> Si todavía no existe `$APP/sokker.war`, no usar `chown --reference`: establecer explícitamente el usuario y grupo con los que ejecuta Tomcat.

## Errores de parsing HTTP del registro

Los mensajes `Invalid character found in method name`, `Invalid character found in the request target` e `Invalid chunk` se producen en el conector HTTP de Tomcat, antes de que la petición alcance un servlet. No son excepciones de la aplicación y no se arreglan con filtros Java.

- Bytes que comienzan por `0x16 0x03` son característicos de un inicio de handshake TLS. Si aparecen en `http-nio-80`, algún cliente está intentando hablar HTTPS con el puerto HTTP 80. Mantener HTTP en 80 y TLS en 443; si hay proxy inverso, terminar TLS en el proxy y mantener el conector Tomcat privado/protegido según esa arquitectura.
- Rutas con caracteres no permitidos y chunks inválidos suelen ser sondeos automatizados o clientes defectuosos. No relajar la validación RFC del conector para aceptarlos.
- La cookie `fly_geo` inválida se descarta por Tomcat. Al ser una cookie aportada por el cliente/proxy, no hay que modificar la aplicación para aceptarla.
- El aviso de `TldScanner` sobre JAR sin TLD es informativo y no requiere corrección funcional.

Para reducir estos intentos, limitar el acceso directo al conector Tomcat mediante firewall/proxy y exponer solo los puertos necesarios. La configuración concreta de `server.xml`, proxy y firewall debe revisarse en el servidor: no está versionada en este repositorio y no es seguro inventar cambios de infraestructura desde el código de la aplicación.


## Entorno de ejecución: local y producción

Las tareas que envían backups o sincronizan datos globales de Factor X y seleccionadores están deshabilitadas por defecto. En el Tomcat productivo hay que habilitarlas explícitamente en el proceso Java:

```bash
-Dsokker.environment=production
```

También se admite la variable de entorno `SOKKER_ENVIRONMENT=production`. Sin uno de esos valores, la aplicación se considera local y no genera ni envía backups ni actualiza Factor X o seleccionadores. No activar esta opción en el Tomcat de desarrollo.

En instalaciones systemd, el parámetro JVM debe añadirse a la configuración de arranque de Tomcat (por ejemplo, `CATALINA_OPTS` en el fichero de entorno del servicio) y comprobarse en el proceso después de reiniciar. La configuración del servidor no está versionada en este repositorio.
