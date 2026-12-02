# Informe de estado de AdisDB 0.19.111

**Corte:** 2 de diciembre de 2026  
**Estado:** prevalidación del artefacto sandbox compilada; publicación Git pendiente del usuario  
**Entrega:** el diálogo evita iniciar una validación con una carpeta incompleta.

## Corrección aplicada

- `up.sql` y `verify.sql` son obligatorios para habilitar **Ejecutar sandbox**.
- `down.sql` se identifica como limpieza compensatoria opcional; si no existe, la pantalla informa que la limpieza será manual.
- El diálogo muestra el estado de la carpeta antes de abrir una conexión aislada.
- El resultado de la ejecución continúa regresando a Database DevOps como “Sandbox aprobado” o “Sandbox no aprobado”.

## Verificación

- `build.ps1`: OK con JDK 17.
- ZIP generado con marcador interno `0.19.111`.
- ZIP y manifiesto validados con el mismo SHA-256: `8d562c2870d4a0d2dc0c24b37ed78a989b8dff5b4a8ef7f3b561f9186b882649`.
- La batería integral requiere una sesión Windows interactiva para las pruebas dependientes de IA local, portapapeles y controladores reales.

## Pendientes reales

- Proveedores aislados reales para MySQL/MariaDB, PostgreSQL, SQL Server y Oracle.
- Integrar el resultado aprobado en una pantalla final de revisión antes de aplicar migraciones.
- Pruebas visuales de estados aprobado, fallido, cancelado y artefacto incompleto.
- Firma verificable del manifiesto y aceptación en sistemas con permisos restringidos.

No se hizo `push` automáticamente.

## Artefacto entregable

- Paquete: `dist/AdisDB-0.19.111-win64.zip`
- Tamaño: 39.793.957 bytes
- Manifiesto: `dist/update-manifest.json` actualizado a 0.19.111.
