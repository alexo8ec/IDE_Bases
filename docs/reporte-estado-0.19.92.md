# Informe de estado de AdisDB 0.19.92

**Corte documentado:** 1 de diciembre de 2026  
**Entrega:** P0.1 — auditoría trazable y catálogo FULL  
**Estado:** paquete local preparado; publicación remota pendiente de autorización y verificación  
**Paquete:** `dist/AdisDB-0.19.92-win64.zip`

## Cambios verificables

- `MetadataCatalog.ReadOptions` ahora declara los modos `FAST`, `ADAPTIVE`, `FULL`, `INCREMENTAL`, `ON_DEMAND` y `SNAPSHOT`.
- `ReadOptions.full()` evita el corte adaptativo de 200 tablas y recupera relaciones e índices para todos los objetos leídos, comprobando cancelación entre tablas.
- La clave del caché incorpora la política de lectura para impedir que un snapshot rápido se reutilice como una lectura completa.
- `MetadataCatalogFullModeTest` construye un catálogo sintético de 201 tablas y verifica que el modo adaptativo omite relaciones mientras `FULL` recorre las 201 tablas y sus tres lecturas de relación.
- Se añadieron `docs/TEST_MATRIX.md`, `docs/PROFESSIONAL_PARITY_MATRIX.md`, `docs/CORE_ARCHITECTURE.md` y `CHANGELOG.md`.

## Auditoría del repositorio

- Los nombres indicados por el prompt se contrastaron con el código real. `SchemaRepositoryReader` y `SqlProjectService` están en `com.nexodb.tools`; `SecretStore` está en `com.nexodb.util`; el editor es `SqlEditorPane`.
- El núcleo existente conserva compatibilidad con Swing, perfiles, conexiones, caché, licencias y formatos actuales.
- La enumeración profunda de objetos programables sigue dependiendo de adaptadores por motor; el catálogo JDBC base todavía enumera principalmente tablas, vistas y columnas.

## Verificación

- `build.ps1`: correcto con JDK 17.
- `MetadataCatalogFullModeTest`: correcto.
- `git diff --check`: correcto antes de preparar la entrega.
- Las pruebas de servidores reales, versiones, ediciones, permisos y laboratorios aislados siguen `NOT_VERIFIED`.
- La batería gráfica requiere una sesión con display; la ejecución headless no se presenta como UI aprobada.
- `AiClientTest` permanece `BLOCKED` en este entorno por la restricción de conexiones loopback.

## Próxima fase

La siguiente entrega debe consolidar los adaptadores de PostgreSQL, Oracle, MongoDB y SQL Server con una matriz de permisos y pruebas reales. No se marcarán como verificadas por tener únicamente consultas de catálogo compiladas.

El SHA-256 del paquete es `57963da0b84f8d9e55bd512a32edada69c23cc47d4c18e1ff2e47d3b65f2d755` y coincide con `dist/update-manifest.json`. La publicación en GitHub no se ejecuta automáticamente.
