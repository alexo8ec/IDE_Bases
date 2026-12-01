# Informe de estado de AdisDB 0.19.90

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilación local preparada para Windows; publicación remota pendiente de confirmación  
**Paquete:** `dist/AdisDB-0.19.90-win64.zip`

## Cambios verificables de esta entrega

- Se eliminó la recarga automática duplicada de la primera página de resultados. La paginación adicional se ejecuta únicamente al navegar, reduciendo lecturas y bloqueos en consultas grandes.
- Los resultados conservan el catálogo de origen; al cambiar de base se detienen conteos, filtros, paginación y precargas incompatibles y se muestra una indicación para ejecutar nuevamente.
- Database DevOps mantiene visible la tabla de cambios y su área de revisión aun cuando la comparación asíncrona termina después del primer layout.
- El diagnóstico de rendimiento usa un icono vectorial estable y los paneles liberan trabajadores al cerrar.

## Verificación realizada

- `build.ps1`: compilación completa correcta con JDK 17.
- `QuerySafetyTest`: cinco ejecuciones consecutivas correctas.
- `QueryGridIntegrationTest`: correcto, incluido el ciclo de edición y refresco.
- `DatabaseDevOpsPanelTest`: correcto, incluida la visibilidad del selector.
- `PackagedVersionTest`: correcto para el JAR generado con la versión 0.19.90.

## Artefactos y pendientes

La versión se fija en `VERSION` como `0.19.90`. El SHA-256 del paquete generado es `6c74f1b5b003a52925fd3f65e485dc907a59bc26ecc82ca9c10e585c88273960` y coincide con `dist/update-manifest.json`. La publicación en GitHub queda pendiente de autorización/verificación del remoto.

Continúan pendientes las pruebas reales por versión, edición y permisos, los adaptadores avanzados de PostgreSQL, Oracle y MongoDB, el sandbox de `verify.sql`, el despliegue controlado por ambiente, CI/CD real y la superficie CLI/MCP.
