# Informe de estado de AdisDB 0.19.115

**Corte:** 3 de diciembre de 2026  
**Estado:** cambios locales preparados; no se hizo `push`.  
**Fase:** perfiles persistentes por ambiente para promoción DevOps.

## Cambios implementados

- Se creó `MigrationEnvironmentStore`, que conserva solamente el identificador del perfil vinculado a `laboratorio`, `staging` y `produccion`.
- Las contraseñas, claves SSH y tokens siguen fuera de esta configuración; continúan en el almacén seguro existente.
- La revisión final recupera el vínculo del ambiente seleccionado y preselecciona la conexión correcta cuando está abierta.
- Si existe un vínculo y el perfil no está abierto, el botón de aplicación queda bloqueado y se explica qué perfil debe conectarse.
- Cuando un ambiente todavía no tiene vínculo, la confirmación explícita guarda el perfil destino elegido para usos posteriores.
- La revalidación contra el destino y la auditoría de 0.19.114 se conservan sin cambios.

## Verificación realizada

- `MigrationEnvironmentStore` y `MigrationDeploymentDialog` compilaron con JDK 17 junto con las clases previamente verificadas.
- No se ejecutaron conexiones reales ni se modificaron bases de datos.
- La prueba H2/JDBC de aprobación sigue compilando, pero su ejecución queda pendiente porque el proceso no devolvió control dentro de 15 segundos.

## Pendiente real

- Completar políticas de permisos por ambiente y confirmaciones diferenciadas para laboratorio, staging y producción.
- Ejecutar laboratorios reales MySQL/MariaDB, PostgreSQL, SQL Server y Oracle cuando Docker/Testcontainers y credenciales aisladas estén disponibles.
- Paquete generado: `dist/AdisDB-0.19.115-win64.zip`, 39.813.581 bytes, SHA-256 `8dc5741d02297d758a7021ecbaef205d55f42fad34c48f1b10b105fa6167505e`.
- `tools/verify-release-artifacts.ps1` terminó correctamente contra el manifiesto y el ZIP 0.19.115; no se hizo `push`.
