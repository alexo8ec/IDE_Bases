# Informe de estado de AdisDB 0.19.99

**Corte documentado:** 1 de diciembre de 2026  
**Entrega:** P0.8 — catálogo nativo y revisión Database DevOps estable  
**Estado:** compilación y paquete Windows verificables; manifiesto y ZIP disponibles por HTTPS en `origin/main`
**Paquete:** `dist/AdisDB-0.19.99-win64.zip`

**SHA-256 del paquete:** `94640319396a1f1d4eebc4c8a6b7d20154f8a0dbe353bcb20fb6213f3583fcd5` (coincide con `dist/update-manifest.json`).

## Cambios verificables

- La frontera `DatabaseAdapter` expone la enumeración de esquemas mediante JDBC sin inventar esquemas cuando el controlador no los ofrece.
- MySQL/MariaDB enumeran procedimientos, funciones, triggers y eventos desde `INFORMATION_SCHEMA` cuando se solicita una lectura nativa.
- SQLite enumera únicamente triggers de usuario desde `sqlite_master` y excluye nombres internos `sqlite_%`.
- Database DevOps separa la selección, el estado y las acciones inferiores mediante layouts independientes; la revisión de tres vías mantiene visibles sus tres fuentes y sus botones de resolución.
- La comparación conserva el divisor mínimo y no deja que los mensajes extensos oculten la tabla de cambios o los controles de migración.

## Verificación ejecutada

- `build.ps1`: compilación correcta con JDK 17.
- `test.ps1`: batería integral terminada con código 0.
- `SchemaCatalogAdapterTest`, `MysqlNativeCatalogTest` y `SqliteNativeCatalogTest`: correctas.
- `DatabaseDevOpsPanelTest`: correcta; verifica la tabla cargada, el divisor y la separación de los estados inferiores.
- El paquete Windows y `dist/update-manifest.json` se regeneraron con versión `0.19.99`, canal `STABLE` y SHA-256 coherente.

## Limitaciones y pendientes

- Las pruebas nativas siguen siendo de contrato; faltan laboratorios reales por versión, edición y permisos para cada motor.
- La comparación Database DevOps todavía no despliega automáticamente ni sustituye la revisión humana; los conflictos no deben convertirse en migraciones sin resolver.
- PostgreSQL, Oracle y MongoDB conservan superficies avanzadas pendientes (permisos, CRUD documental, Explain, administración y pruebas reales).
- No se ejecutaron operaciones Git desde esta sesión. El estado actual de `origin/main` ya sirve el manifiesto y el ZIP esperados por el actualizador; quedan dos ajustes documentales locales pendientes de incorporar si se desea que el README y este informe coincidan exactamente con la URL remota.

