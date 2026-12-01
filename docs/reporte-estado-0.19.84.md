# Informe de estado de AdisDB 0.19.84

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilación local preparada para Windows; publicación remota pendiente de confirmación  
**Paquete previsto:** `dist/AdisDB-0.19.84-win64.zip`

## Cambios verificables de esta entrega

- Database DevOps ya no puede ocultar la lista de cambios por un divisor vertical inicializado antes de que la ventana tenga tamaño real.
- El divisor se restaura una sola vez después del layout; los ajustes posteriores del usuario se respetan.
- La selección de cambios permanece visible mientras termina la comparación asíncrona del catálogo y el repositorio.
- `DatabaseDevOpsPanelTest` valida una comparación real con catálogo simulado, espera la tarea asíncrona y comprueba que las filas y el selector siguen visibles.
- Se conservan la identidad normalizada del catálogo, los estados de permisos no destructivos, la comparación de tres vías, la cancelación y las mejoras anteriores del editor SQL.

## Verificación realizada

- `build.ps1`: compilación completa correcta con JDK 17.
- Compilación de todas las fuentes de prueba: correcta.
- `MetadataCatalogTest`, `SchemaMetadataReaderTest`, `ThreeWaySchemaDiffTest`, `DatabaseDevOpsPanelTest`, `QueryPagingUiTest`, `QueryTabsTest` y `SqlProjectPanelTest`: correctos.
- La batería integral debe repetirse con portapapeles de Windows disponible; la ejecución anterior quedó limitada en `QueryGridIntegrationTest` por `cannot open system clipboard`.

## Artefactos

La versión se fija en `VERSION` como `0.19.84`. El empaquetado generó `dist/AdisDB-0.19.84-win64.zip` y actualizó `dist/update-manifest.json`. El SHA-256 local es `b66a630d875e453ef5c6763f6eb07e2e932cafe883538b0c8b175fc2623775a8`. No se declara publicación en GitHub hasta comprobar el remoto y descargar el manifiesto desde allí.

## Pendientes principales

1. Ejecutar la matriz real por versión, edición y permisos para cada motor.
2. Completar adaptadores avanzados de PostgreSQL, Oracle y MongoDB.
3. Añadir dependencias derivadas de vistas, procedimientos y funciones al catálogo.
4. Terminar la confirmación de migraciones con despliegues controlados por ambiente.
5. Completar sandbox de `verify.sql`, CLI/MCP, CI/CD real y pruebas gráficas de diagramas grandes.
