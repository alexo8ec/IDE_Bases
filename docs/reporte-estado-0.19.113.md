# Informe de estado de AdisDB 0.19.113

**Corte:** 2 de diciembre de 2026  
**Estado:** compilación local preparada; publicación Git pendiente del usuario  
**Objetivo de la entrega:** consumir la aprobación del sandbox antes de ejecutar migraciones generadas por Database DevOps.

## Corrección aplicada

- Los artefactos creados por Database DevOps incluyen `format`, `source` y `requiresApproval` en `metadata.json`.
- `MigrationApprovalService.read` carga `approval.json` y valida su formato, campos y fecha.
- `validateForDeployment` recalcula el hash de `up.sql`, `down.sql`, `verify.sql` y `metadata.json`, valida el hash de aprobación y compara el motor con el destino.
- `MigrationService.plan` marca como bloqueada una migración protegida sin aprobación, con aprobación manipulada o con motor incompatible; las migraciones antiguas sin esa marca mantienen compatibilidad.
- `MigrationPanel` informa el número de migraciones bloqueadas y muestra el motivo de aprobación en lugar de presentar un estado ambiguo sin pendientes.
- Antes de aplicar, una pantalla modal muestra destino, motor, migraciones pendientes y cantidad de aprobaciones verificadas; solo el botón explícito **Aplicar migraciones** inicia la ejecución.
- Cada intento de despliegue registra `MIGRATION_APPLY` en la auditoría local con resultado `OK`, `FAILED` o `CANCELLED`; no se guardan SQL, datos ni credenciales.
- La revisión final permite elegir `laboratorio`, `staging` o `produccion`; exige confirmación explícita y registra el ambiente elegido.
- La prueba dirigida cubre lectura, aprobación válida y rechazo después de modificar `up.sql`.

## Verificación

- Compilación dirigida de todas las fuentes Java con JDK 17: completada.
- JAR actualizado con `MigrationApprovalService`, `MigrationDeploymentDialog` y la versión `0.19.113`.
- `git diff --check`: sin errores de espacios; solo advertencias de normalización CRLF propias del entorno.
- La ejecución H2/JDBC de la prueba dirigida puede quedar pendiente en esta sesión si el controlador o OneDrive no devuelve el control; no se declara como pasada sin observar su salida.

## Artefacto entregable

- Paquete: `dist/AdisDB-0.19.113-win64.zip`
- Tamaño: 39.805.283 bytes
- SHA-256: `b5edef7ffbfb414abd7d502dcb5ce0050f17afe762ec026afaa84bfcee608af2`
- Manifiesto: `dist/update-manifest.json` actualizado a 0.19.113.

## Pendientes reales

- Promoción real entre ambientes con conexiones destino separadas y políticas por ambiente.
- Proveedores aislados reales para MySQL/MariaDB, PostgreSQL, SQL Server y Oracle.
- Firma externa del manifiesto, protección contra downgrade y pruebas de actualización con permisos restringidos.

No se hizo `push` automáticamente.
