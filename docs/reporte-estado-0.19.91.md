# Informe de estado de AdisDB 0.19.91

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilación local preparada para Windows; publicación remota pendiente de confirmación  
**Paquete:** `dist/AdisDB-0.19.91-win64.zip`

## Cambios verificables de esta entrega

- Los controles de paginación, acciones de resultados, búsqueda, selección de archivos y calendarios dejaron de depender de glifos Unicode. Ahora utilizan `IconFactory` con iconos vectoriales estables, tooltips y tamaños coherentes.
- Database DevOps muestra un icono semántico junto a cada objeto: tabla, vista, índice, procedimiento, función, trigger, evento, secuencia, paquete, tipo y objeto genérico.
- Data Dictionary y la revisión de tres vías comparten la misma representación visual de objetos para evitar cuadrados o símbolos ambiguos según la fuente instalada.
- El Explorador de objetos abre con un ancho compacto de 260–280 px. El separador continúa siendo redimensionable y los espacios guardados con el ancho anterior se normalizan al abrirse.
- Se conservaron las correcciones previas de cancelación, resultados por catálogo, primera página sin recarga duplicada y visibilidad de la tabla de cambios de Database DevOps.

## Verificación realizada

- `build.ps1`: compilación completa correcta con JDK 17.
- `DatabaseDevOpsPanelTest`: correcto, incluida la visibilidad del selector y el renderizado de cambios.
- `git diff --check`: sin errores de espacios o parches incompletos.
- Se revisaron los controles de la interfaz para eliminar los glifos de flechas, cierre, búsqueda, exploración de archivos y paginación que podían aparecer como cuadrados.
- `QueryGridIntegrationTest` requiere una sesión gráfica en este entorno; la ejecución headless no es válida para una prueba que crea ventanas. La batería integral tampoco se declara completa porque el entorno restringe conexiones loopback para `AiClientTest`.

## Artefactos y pendientes

La versión se fija en `VERSION` como `0.19.91`. El SHA-256 del paquete es `f086abdee5625bfd32a12ff91c3736f202fb0a3ef86219c7812b4860829db3d8` y coincide con `dist/update-manifest.json`. La publicación en GitHub queda pendiente de autorización/verificación del remoto.

Continúan pendientes las pruebas reales por versión, edición y permisos, los adaptadores avanzados de PostgreSQL, Oracle y MongoDB, el sandbox de `verify.sql`, el despliegue controlado por ambiente, CI/CD real y la superficie CLI/MCP.
