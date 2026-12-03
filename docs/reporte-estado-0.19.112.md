# Informe de estado de AdisDB 0.19.112

> Este informe corresponde a la versión terminada y publicada 0.19.112. La siguiente entrega en desarrollo es 0.19.113.

**Corte:** 2 de diciembre de 2026  
**Estado:** aprobación verificable de migraciones compilada; publicación Git pendiente del usuario  
**Entrega:** el sandbox puede generar una aprobación ligada al artefacto y al entorno aislado.

## Corrección aplicada

- El botón **Aprobar resultado** aparece habilitado únicamente después de un sandbox exitoso.
- Se genera `approval.json` con el hash de `up.sql`, `down.sql`, `verify.sql` y `metadata.json`.
- La aprobación incorpora motor, entorno, identidad, ejecución del proveedor y huellas estructurales inicial/final.
- Si se modifica el artefacto o cambia el contexto verificado, la aprobación deja de coincidir.
- La acción no ejecuta SQL ni despliega cambios; solo registra la aprobación explícita para la revisión posterior.

## Verificación

- `build.ps1`: OK con JDK 17.
- `MigrationApprovalServiceTest`: añadido para comprobar creación e invalidación por modificación del artefacto.
- La prueba específica se compiló, pero su ejecución H2/JDBC no devolvió control en este entorno; queda `BLOCKED` para una sesión interactiva.
- La batería integral sigue requiriendo una sesión Windows interactiva para IA local, portapapeles y controladores reales.

## Pendientes reales

- La versión siguiente consume `approval.json` en el servicio de migraciones y rechaza artefactos DevOps sin aprobación coincidente; queda pendiente la pantalla final de despliegue.
- Proveedores aislados reales para MySQL/MariaDB, PostgreSQL, SQL Server y Oracle.
- Firma externa del manifiesto de actualización y aceptación en sistemas con permisos restringidos.

No se hizo `push` automáticamente.

## Artefacto entregable

- Paquete: `dist/AdisDB-0.19.112-win64.zip`
- Tamaño: 39.798.604 bytes
- SHA-256: `fa18ae988ce08b7d006c0a8eb919be0edbc2a7c7ed491a8c42852993a4d3fe94`
- Manifiesto: `dist/update-manifest.json` actualizado a 0.19.112.
