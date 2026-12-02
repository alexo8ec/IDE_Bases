# Informe de estado de AdisDB 0.19.105

**Corte documentado:** 1 de diciembre de 2026  
**Entrega:** copia de tablas tolerante entre motores y alineación numérica de resultados  
**Estado:** compilación y paquete Windows generados localmente; publicación Git pendiente del usuario  
**Paquete:** `dist/AdisDB-0.19.105-win64.zip`  
**SHA-256:** `d2dd3a8265ffb7493f8ac83fa9c05b4b9af6b73d56a070a3ca45993c363a5912`  
**Tamaño:** 39.778.898 bytes

## Cambios verificables

- La copia de tablas traduce tipos JDBC y defaults entre motores relacionales compatibles.
- Si el destino todavía rechaza un default heredado —por ejemplo `created_at` en MySQL con un valor no válido para el modo SQL activo— la operación reintenta la creación sin defaults y muestra una advertencia detallada. La tabla de origen nunca se modifica.
- Se mantienen el reemplazo opcional, la copia por lotes, la reanudación por clave primaria y la verificación posterior.
- Los valores de `DECIMAL`, `NUMERIC`, `DOUBLE`, `FLOAT`, `REAL`, `BIGINT`, `INT`, `SMALLINT` y `TINYINT` se alinean a la derecha en las cuadrículas de resultados; texto, fechas y valores nulos permanecen alineados a la izquierda.
- El historial de versiones se incluye dentro del paquete a partir de `CHANGELOG.md` y está disponible desde **Ayuda → Historial de versiones…** y desde el detalle de una actualización.

## Verificación ejecutada

- `build.ps1`: compilación correcta con JDK 17.
- `TableCopyDialectTest`: OK para tipos portables y defaults incompatibles.
- `ResultNumericAlignmentTest`: OK para tipos numéricos JDBC y exclusión de texto/fechas.
- `VersionHistoryTest`: OK; el changelog se incluye en el JAR y la primera entrada coincide con `VERSION`.
- La batería integral `test.ps1` pasó con el cambio de versión, incluida la prueba local del cliente IA con permiso temporal de red local; no se publicaron cambios automáticamente.

## Pendientes

- Tipos propietarios, índices, triggers, particiones, rutinas y permisos requieren reglas específicas por motor.
- MongoDB y Snowflake no se presentan como copia relacional completa.
- Los laboratorios Docker/Testcontainers siguen pendientes de ejecución con credenciales aisladas.
