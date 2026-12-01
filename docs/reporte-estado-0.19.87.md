# Informe de estado de AdisDB 0.19.87

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilación local preparada para Windows; publicación remota pendiente de confirmación  
**Paquete:** `dist/AdisDB-0.19.87-win64.zip`

## Cambios verificables de esta entrega

- SQL Server obtiene su edición con `SERVERPROPERTY('Edition')` mediante una consulta de solo lectura.
- Si el catálogo nativo no está disponible, el catálogo conserva la edición detectada desde JDBC y registra la limitación en las advertencias.
- Se mantiene la identidad normalizada del usuario, versión de producto, controlador, modo de solo lectura y estados de permisos sin ejecutar una escritura de prueba.
- Se conservan las consultas set-based de dependencias y la regresión del selector visible de Database DevOps.

## Verificación realizada

- `build.ps1`: compilación completa correcta con JDK 17.
- `MetadataCatalogTest`: correcto, incluida la consulta de edición de SQL Server.
- `MetadataDependencyReaderTest`: correcto.
- `DatabaseDevOpsPanelTest`: correcto.
- `PackagedVersionTest`: versión del JAR, manifiesto y `VERSION` coherentes.
- La batería integral sigue requiriendo una sesión gráfica con portapapeles de Windows; `QueryGridIntegrationTest` no se presenta como aprobado en entorno sin portapapeles.

## Artefactos

La versión se fija en `VERSION` como `0.19.87`. El paquete Windows se genera localmente en `dist/AdisDB-0.19.87-win64.zip`; su SHA-256 local es `b81c341e9745aaa60a1a90c1e38a3894cd6cb465f36e64bf7386b3342fd92a8b`. No se declara publicación en GitHub hasta comprobar el remoto y descargar el manifiesto desde allí.

## Pendientes principales

1. Ejecutar la matriz real por versión, edición y permisos para cada motor.
2. Validar las dependencias contra servidores reales, incluyendo rutinas y objetos no visibles para usuarios restringidos.
3. Completar adaptadores avanzados de PostgreSQL, Oracle y MongoDB.
4. Terminar la confirmación de migraciones con despliegues controlados por ambiente.
5. Completar sandbox de `verify.sql`, CLI/MCP, CI/CD real y pruebas gráficas de diagramas grandes.
