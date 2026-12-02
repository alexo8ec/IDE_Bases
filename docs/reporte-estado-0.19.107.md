# Informe de estado de AdisDB 0.19.107

**Corte:** 2 de diciembre de 2026  
**Estado:** compilación local; publicación Git pendiente del usuario  
**Entrega:** reemplazo seguro de tablas mediante staging.

## Cambios verificables

- Al reemplazar una tabla existente, AdisDB crea una tabla temporal, valida estructura y copia datos antes de promoverla.
- MySQL/MariaDB usan `RENAME TABLE`; PostgreSQL, Oracle, SQLite y H2 usan renombrado controlado con intento de restauración.
- SQL Server y motores sin intercambio confiable rechazan el reemplazo sin borrar el destino.
- Los defaults se siguen resolviendo individualmente con las políticas `STRICT`, `COMPATIBLE` y `BEST_EFFORT`.

## Pruebas

- `build.ps1`: OK con JDK 17.
- `TableCopyStagingTest`: OK con H2 real.
- `TransferCompatibilityPolicyTest` y `TableCopyDialectTest`: OK.
- `test.ps1`: batería integral aprobada después del cambio.

## Pendientes

- Laboratorios reales por versión/edición de cada motor; Docker sigue siendo requisito para ejecutarlos.
- Transferencia completa de índices, triggers, rutinas, particiones y permisos.
- Data Compare por hashes, checkpoints persistentes y Data Transfer Center para múltiples objetos.

El paquete y su SHA-256 se registran en `dist/update-manifest.json`. No se hizo `commit` ni `push` automáticamente.
