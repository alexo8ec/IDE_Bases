# Informe de estado de AdisDB 0.19.89

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilación local preparada para Windows; publicación remota pendiente de confirmación  
**Paquete:** `dist/AdisDB-0.19.89-win64.zip`

## Cambios verificables de esta entrega

- Database DevOps recupera el divisor cuando la tabla de cambios queda colapsada durante la apertura o el redimensionado, manteniendo visibles la selección y las pestañas Migración, Rollback y Tres vías.
- Los resultados SQL quedan ligados al catálogo donde fueron obtenidos. Al cambiar de base se cancelan conteos, paginación y precargas incompatibles; el resultado visible explica que debe volver a ejecutarse en la base activa.
- Las páginas auxiliares pendientes se cancelan al retirar una cuadrícula y los paneles liberan trabajadores al cerrar la pestaña o la aplicación.
- El enlace Diagnóstico usa un icono vectorial estable, sin depender de glifos de fuente que podían aparecer como un rectángulo.

## Cómo se usa Database DevOps

1. Abre **Herramientas avanzadas → Database DevOps** con una conexión y un proyecto SQL.
2. **Comparar ahora** lee el catálogo de la base y el repositorio; no ejecuta cambios.
3. En **Cambios detectados**, selecciona una fila para revisar el SQL propuesto y el rollback.
4. Marca únicamente los objetos que quieras incluir. En **Tres vías** resuelve conflictos indicando si prevalece la base, el repositorio o el espacio local.
5. Pulsa **Diseñar migración** para crear `up.sql`, `down.sql`, `verify.sql` y `metadata.json` dentro del proyecto. El SQL se abre para revisión; no se aplica automáticamente.
6. Revisa el script, valida dependencias y aplica la migración desde el flujo de migraciones cuando tengas el ambiente y permisos confirmados.

## Verificación realizada

- `build.ps1`: compilación completa correcta con JDK 17.
- `DatabaseDevOpsPanelTest`: correcto, incluida la comparación asíncrona y la visibilidad del selector.
- `QueryGridIntegrationTest`: correcto, incluido el ciclo de edición, refresco, filtros, pegado, temas y autocompletado.
- `QuerySafetyTest`: correcto en ejecución aislada; la batería completa continúa siendo sensible a tareas gráficas/auxiliares y debe repetirse antes de declarar la publicación final.

## Artefactos y pendientes

La versión se fija en `VERSION` como `0.19.89`. El SHA-256 del paquete es `8d9bccdba00704ca6131f768326e1dd0fb7cfcd9b0f8e8d88380a3f70af1eed8` y coincide con `dist/update-manifest.json`. La publicación en GitHub queda pendiente de autorización/verificación del remoto.

Siguen pendientes la matriz real por versión, edición y permisos, los adaptadores avanzados de PostgreSQL, Oracle y MongoDB, el sandbox de `verify.sql`, el despliegue controlado por ambiente, CI/CD real y la superficie CLI/MCP.

