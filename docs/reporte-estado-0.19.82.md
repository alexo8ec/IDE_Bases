# Informe de estado de AdisDB 0.19.82

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilación local preparada para Windows; publicación remota pendiente de confirmación  
**Paquete previsto:** `dist/AdisDB-0.19.82-win64.zip`  

## Cambios verificables de esta entrega

- Las pestañas de consulta vuelven a marcar como disponible el resultado de la consulta activa después de cambiar de SQL.
- Si una cuadrícula pierde la selección al cambiar de pestaña, recupera una selección inicial segura cuando tiene filas; las acciones no quedan inertes por un estado visual desactualizado.
- Los controles de paginación usan flechas de texto compactas (`|◀`, `◀`, `▶`, `▶|`) para evitar cuadros cuando el sistema no dispone del icono de fuente.
- Las consultas permanecen en solo lectura al abrirse; la edición se activa de forma explícita y las tablas sin clave primaria no se anuncian como editables.
- El panel de proyectos SQL selecciona el archivo por su ruta real y ya no depende de que el script aparezca en una fila fija del árbol cuando existen archivos internos del proyecto.
- Se conservan las mejoras anteriores de catálogo normalizado, comparación de tres vías, cancelación, diagramas grandes, navegación y panel Database DevOps.

## Verificación realizada

- `build.ps1`: compilación completa correcta con JDK 17.
- `QueryTabsTest`: correcto; valida aislamiento de consultas, restauración de resultados, búsqueda y resaltado.
- `SqlProjectPanelTest`: correcto; valida árbol del proyecto, guardado, historial Git y apertura segura en consulta.
- `QueryPagingUiTest`, `ForeignKeyLookupWindowTest` y `QueryEditIntegrationTest`: correctos; cubren flechas, selección modal, edición segura y transacciones.
- La batería completa avanzó hasta `QueryGridIntegrationTest`, donde Windows rechazó el acceso al portapapeles del sistema (`cannot open system clipboard`). Es una limitación del entorno de prueba y debe repetirse con el portapapeles disponible; no se marca como fallo funcional de AdisDB.

## Artefactos

La versión se fija en `VERSION` como `0.19.82`. El empaquetado generó `dist/AdisDB-0.19.82-win64.zip` y `dist/update-manifest.json`; el manifiesto contiene el SHA-256 `e00ac7e9c93c75b37f8dc6e455851331bd4e1051e59db4cf3d4ca77cbfa05e46`. No se declara publicación en GitHub hasta comprobar el remoto y descargar el manifiesto desde allí.

## Pendientes principales

1. Ejecutar la matriz real por versión, edición y permisos para cada motor.
2. Completar adaptadores avanzados de PostgreSQL, Oracle y MongoDB.
3. Terminar la confirmación de migraciones con despliegues controlados por ambiente.
4. Completar sandbox de `verify.sql`, CLI/MCP y CI/CD real.
5. Ejecutar pruebas gráficas de actualización, licencia, notificaciones y diagramas de más de 500 tablas.
