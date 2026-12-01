# Informe de estado de AdisDB 0.19.85

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilación local preparada para Windows; publicación remota pendiente de confirmación  
**Paquete:** `dist/AdisDB-0.19.85-win64.zip`

## Cambios verificables de esta entrega

- `MetadataCatalog.Snapshot` conserva una lista inmutable de dependencias normalizadas sin romper el constructor anterior.
- `MetadataDependencyReader` consulta dependencias en bloque, con rutas nativas para MySQL/MariaDB, SQL Server, PostgreSQL y Oracle; SQLite y otros motores degradan sin bloquear la lectura.
- Las claves foráneas se representan también como dependencias estructurales y las dependencias participan en la huella SHA-256 del catálogo.
- La lectura es tolerante a permisos insuficientes o controladores que no implementen la consulta: se registra una advertencia y se conserva el resto del snapshot.
- Se mantiene la corrección del divisor de Database DevOps para que la lista de cambios y las pestañas de Migración, Rollback y Tres vías permanezcan visibles tras la carga asíncrona.

## Verificación realizada

- `build.ps1`: compilación completa correcta con JDK 17.
- Compilación de todas las fuentes de prueba: correcta.
- `MetadataCatalogTest`, `SchemaMetadataReaderTest`, `ThreeWaySchemaDiffTest`, `DatabaseDevOpsPanelTest`, `QueryTabsTest` y `SqlProjectPanelTest`: correctos.
- La batería integral debe repetirse con portapapeles de Windows disponible; la ejecución anterior quedó limitada en `QueryGridIntegrationTest` por `cannot open system clipboard`.

## Artefactos

La versión se fija en `VERSION` como `0.19.85`. El paquete Windows se genera localmente en `dist/AdisDB-0.19.85-win64.zip`; su SHA-256 local es `cbb27ab627bd4896c2f8d096d0b7bf0e76d6b59ca6837f899bea447a60d0d716`. El manifiesto se actualiza durante el empaquetado. No se declara publicación en GitHub hasta comprobar el remoto y descargar el manifiesto desde allí.

## Pendientes principales

1. Ejecutar la matriz real por versión, edición y permisos para cada motor.
2. Añadir pruebas reales de las consultas de dependencias y cubrir rutinas/objetos no visibles para usuarios restringidos.
3. Completar adaptadores avanzados de PostgreSQL, Oracle y MongoDB.
4. Terminar la confirmación de migraciones con despliegues controlados por ambiente.
5. Completar sandbox de `verify.sql`, CLI/MCP, CI/CD real y pruebas gráficas de diagramas grandes.
