# Informe de estado de AdisDB 0.19.88

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilación local preparada para Windows; publicación remota pendiente de confirmación  
**Paquete:** `dist/AdisDB-0.19.88-win64.zip`

## Cambios verificables de esta entrega

- El catálogo normalizado conserva identidad del motor, edición de SQL Server, permisos observados y dependencias set-based sin ejecutar escrituras de prueba.
- Database DevOps conserva visible el selector y las vistas Migración, Rollback y Tres vías después de una lectura asíncrona.
- La cuadrícula de resultados conserva el modo de edición elegido después de guardar una inserción y refrescar el resultado; eliminar filas vuelve a estar disponible sin activar manualmente Edición.
- La regresión queda cubierta por `QueryGridIntegrationTest` en la secuencia inserción → refresco → selección → eliminación, además de filtros, pegado, temas y autocompletado.

## Verificación realizada

- `build.ps1`: compilación completa correcta con JDK 17.
- `MetadataCatalogTest`: correcto, incluida la consulta de edición de SQL Server.
- `MetadataDependencyReaderTest`: correcto.
- `DatabaseDevOpsPanelTest`: correcto.
- `QueryGridIntegrationTest`: correcto en sesión gráfica con H2 y portapapeles de Windows.
- `PackagedVersionTest`: la verificación del JAR debe repetirse en el entorno de distribución; la compilación y el manifiesto se generaron con la misma versión.
- La batería integral requiere una sesión gráfica con portapapeles; el resto de pruebas de interfaz no se presenta como aprobado en un entorno headless.

## Artefactos

La versión se fija en `VERSION` como `0.19.88`. El paquete Windows se genera localmente en `dist/AdisDB-0.19.88-win64.zip`; su SHA-256 local es `e0db45fc10aa6dbd026e3ad225a6c393026bd5a1426da135d36c5b99386df72b`. No se declara publicación en GitHub hasta comprobar el remoto y descargar el manifiesto desde allí.

## Pendientes principales

1. Ejecutar la matriz real por versión, edición y permisos para cada motor.
2. Validar las dependencias contra servidores reales, incluyendo rutinas y objetos no visibles para usuarios restringidos.
3. Completar adaptadores avanzados de PostgreSQL, Oracle y MongoDB.
4. Terminar la confirmación de migraciones con despliegues controlados por ambiente.
5. Completar sandbox de `verify.sql`, CLI/MCP, CI/CD real y pruebas gráficas de diagramas grandes.
