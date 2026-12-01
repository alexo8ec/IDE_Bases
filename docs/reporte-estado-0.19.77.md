# Informe de estado de AdisDB 0.19.77

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilado y publicado para Windows  
**Paquete:** [AdisDB-win64.zip](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/AdisDB-win64.zip)  
**Manifiesto:** [dist/update-manifest.json](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/update-manifest.json)

Este informe documenta el estado de la fase de catálogo multímotor y la corrección del área de Database DevOps. Sustituye al reporte 0.19.76 como referencia de la versión publicada.

## Avance comprobable

| Área | Estado en 0.19.77 | Evidencia | Pendiente |
|---|---|---|---|
| MongoDB en el explorador | Parcial | Las bases se leen desde el catálogo JDBC disponible y cada base muestra **Colecciones**; las colecciones se marcan como `Colección` | Probar servidores reales, roles, TLS, CRUD, agregaciones y Explain |
| MongoDB nativo | Iniciada | `MongoNativeClient` conserva URI segura, límites, snapshots acotados y cancelación; el menú contextual abre el explorador nativo con datos no secretos precargados | Validación con driver/servidor real y edición de documentos |
| Database DevOps | Iniciada | La comparación mantiene progreso/cancelación y el divisor se coloca después del layout para conservar la tabla de selección junto a Migración, Rollback y Tres vías | Despliegue controlado por ambiente y sandbox de `verify.sql` |
| PostgreSQL | Iniciada | Catálogo nativo y rutinas desde `pg_catalog.pg_proc` | RLS, publicaciones, mantenimiento y permisos reales |
| Oracle | Iniciada | Rutinas top-level y de packages mediante `ALL_PROCEDURES`/`ALL_ARGUMENTS` | PDB, Data Pump, DBMS_XPLAN y permisos reales |
| Diagramas ER | Parcial | Layout por alturas reales y verificación de no superposición en catálogos grandes | Navegación y auto-organización sobre 500+ tablas con relaciones completas |

## Verificación realizada

- `build.ps1`: compilación completa correcta.
- Las 126 fuentes de prueba se compilan correctamente contra el paquete principal y sus dependencias.
- `MongoCatalogSupportTest`: compilación dirigida correcta; cubre deduplicación sin distinguir mayúsculas, selección de base y etiquetas de colecciones.
- La verificación del artefacto de escritorio confirma que `VERSION`, `update-manifest.json`, el paquete versionado y `AdisDB-win64.zip` comparten la versión y el SHA-256 esperado.
- `git diff --check`: sin errores de espacios.
- Las pruebas Java que abren ventanas o permanecen ejecutándose requieren una sesión gráfica estable; no se declara ejecución runtime completa en este entorno.

## Qué falta para cerrar la fase

1. Ejecutar pruebas reales contra MongoDB/Atlas, PostgreSQL y Oracle con permisos de solo lectura, escritura y administración.
2. Mostrar colecciones nativas con sus acciones documentales sin ofrecer operaciones relacionales incompatibles.
3. Completar la comparación base–repositorio–cambios locales con despliegue controlado y recuperación.
4. Continuar la optimización de diagramas para más de 500 tablas y validar exportación/recuperación.

La versión 0.19.77 no declara estas tareas como terminadas hasta contar con evidencia de servidor, permisos y pruebas reproducibles.
