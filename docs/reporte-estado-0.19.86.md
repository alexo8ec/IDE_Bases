# Informe de estado de AdisDB 0.19.86

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilación local preparada para Windows; publicación remota pendiente de confirmación  
**Paquete:** `dist/AdisDB-0.19.86-win64.zip`

## Cambios verificables de esta entrega

- Se corrigieron las consultas MySQL/MariaDB para usar `VIEW_SCHEMA`, `VIEW_NAME`, `TABLE_SCHEMA` y `TABLE_NAME` de `VIEW_TABLE_USAGE`.
- SQL Server utiliza `referenced_schema_name` y `referenced_entity_name`, evitando perder dependencias externas cuyo `referenced_id` sea nulo.
- `MetadataDependencyReaderTest` cubre los contratos de los adaptadores set-based de MySQL/MariaDB, SQL Server, PostgreSQL y Oracle.
- SQLite queda explícitamente sin dependencias programables, sin presentar una capacidad que el motor no posee.
- `MetadataCatalog.Snapshot.dependencies()` continúa siendo inmutable y las dependencias participan en la huella SHA-256.
- Se mantiene la corrección del divisor de Database DevOps para que la lista de cambios y las pestañas de Migración, Rollback y Tres vías permanezcan visibles tras la carga asíncrona.

## Verificación realizada

- `build.ps1`: compilación completa correcta con JDK 17.
- `MetadataDependencyReaderTest`: correcto.
- `MetadataCatalogTest`: correcto.
- `DatabaseDevOpsPanelTest`: correcto.
- `PackagedVersionTest`: versión del JAR, manifiesto y `VERSION` coherentes.
- La batería integral sigue requiriendo una sesión gráfica con portapapeles de Windows; `QueryGridIntegrationTest` no se presenta como aprobado en entorno sin portapapeles.

## Artefactos

La versión se fija en `VERSION` como `0.19.86`. El paquete Windows se genera localmente en `dist/AdisDB-0.19.86-win64.zip`; su SHA-256 local es `2cbf9661c7bd9ae710d73b9911d826e66096c0b2d646aa5c215b7ea1d2c0ff05`. No se declara publicación en GitHub hasta comprobar el remoto y descargar el manifiesto desde allí.

## Pendientes principales

1. Ejecutar la matriz real por versión, edición y permisos para cada motor.
2. Validar las dependencias contra servidores reales, incluyendo rutinas y objetos no visibles para usuarios restringidos.
3. Completar adaptadores avanzados de PostgreSQL, Oracle y MongoDB.
4. Terminar la confirmación de migraciones con despliegues controlados por ambiente.
5. Completar sandbox de `verify.sql`, CLI/MCP, CI/CD real y pruebas gráficas de diagramas grandes.
