# Informe de estado de AdisDB 0.19.106

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilación local; publicación Git pendiente del usuario  
**Objetivo de la entrega:** endurecer la transferencia multimotor y evitar pérdida silenciosa de defaults.

**Paquete:** `dist/AdisDB-0.19.106-win64.zip`  
**SHA-256:** `1cc706621ffd596f60e0f2a52297a914bd231de655c72d10256d92db348308c6`  
**Tamaño:** 39.785.676 bytes

## Cambios verificables

- La copia de tablas ofrece las políticas `STRICT`, `COMPATIBLE` y `BEST_EFFORT`.
- Cuando el destino rechaza un default, se identifica la columna reportada (por ejemplo `updated_at`) y se reintenta omitiendo solo esa expresión. Los defaults portables de las demás columnas se conservan.
- Si el controlador no informa la columna o vuelve a rechazar el DDL, se usa un último reintento sin defaults y se informa explícitamente la pérdida de características.
- El modo estricto no degrada automáticamente: rechaza la operación ante una incompatibilidad.
- La tabla de origen no se modifica y las advertencias quedan en el resultado de la copia.

## Evidencia

- `build.ps1`: compilación correcta con JDK 17.
- `TransferCompatibilityPolicyTest`: OK.
- `TableCopyDialectTest`: OK, incluyendo extracción de `updated_at` desde mensajes de error.
- La batería integral `test.ps1` pasó completa, incluida la prueba local temporal del cliente IA y las pruebas de UI/headless.
- Los laboratorios reales no se declaran aprobados sin Docker y credenciales aisladas; su estado permanece `BLOCKED` cuando el entorno no los ofrece.

## Pendientes reales

- Protección de reemplazos con staging/intercambio por motor.
- Transferencia estructural completa de índices, triggers, rutinas, particiones y permisos.
- Verificación FULL por hashes y comparación de registros.
- Laboratorios MySQL/MariaDB/PostgreSQL/SQL Server/Oracle/MongoDB: actualmente bloqueados si Docker no está disponible.
- Data Transfer Center visual, Data Compare avanzado, Time Machine, CLI/MCP y Vicky siguen en consolidación.

## Artefactos

El paquete y su SHA-256 están reflejados en `dist/update-manifest.json`; el manifiesto debe publicarse junto con el ZIP. No se hizo `push` automáticamente.
