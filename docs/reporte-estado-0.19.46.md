# AdisDB 0.19.46 — Database DevOps

## Implementado

- Nuevo módulo **Herramientas avanzadas → Database DevOps** con la conexión y el repositorio lado a lado.
- Catálogo real de la base conectada mediante `SchemaMetadataReader`.
- Reconocimiento de objetos del repositorio en `schema/tables`, `schema/views`, `schema/procedures`, `schema/functions`, `schema/triggers`, `schema/sequences`, `schema/packages` y `schema/types`.
- Estados visuales: **Solo base**, **Solo repositorio** y **Modificado**, con riesgo y detalle.
- Selección de cambios, vista previa de migración y rollback conservador.
- Botón **Diseñar migración**, que crea `up.sql`, `down.sql`, `verify.sql` y `metadata.json` dentro de una carpeta versionada.
- Plantilla de proyecto ampliada con `adisdb.yml`, catálogo de esquema, ambientes, snapshots, reportes y pruebas.

## Limitaciones conocidas

- Un archivo SQL existente no siempre permite reconstruir un `ALTER` exacto; en esos casos AdisDB muestra una propuesta comentada para revisión.
- La detección de modificación de una definición requiere comparar el DDL normalizado; esta versión marca la presencia conjunta y deja el script para revisión.
- La vista no ejecuta migraciones ni elimina objetos automáticamente.
- La comparación de tres vías, selección de filas individuales y pruebas remotas por permisos siguen siendo la siguiente fase.
