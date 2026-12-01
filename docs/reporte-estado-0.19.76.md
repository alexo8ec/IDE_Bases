# Informe de estado de AdisDB 0.19.76

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilado y publicado para Windows  
**Paquete:** [AdisDB-win64.zip](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/AdisDB-win64.zip)  
**Manifiesto:** [dist/update-manifest.json](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/update-manifest.json)

Este informe reemplaza al reporte 0.19.75 y documenta la integración visible de MongoDB en el explorador de conexiones.

## Avance comprobable

| Área | Estado en 0.19.76 | Evidencia | Pendiente |
|---|---|---|---|
| MongoDB nativo | Iniciada | URI segura, límites, snapshot acotado y cancelación en `MongoNativeClient` | Pruebas contra servidor real, roles, TLS y Atlas |
| Explorador de conexiones | Parcial | El menú contextual de una conexión MongoDB abre `NativeDataExplorerPanel` con host, puerto, usuario y base precargados | Mostrar colecciones nativas dentro del árbol principal |
| PostgreSQL | Iniciada | Catálogo nativo y rutinas desde `pg_proc` | RLS, publicaciones, mantenimiento y permisos reales |
| Oracle | Iniciada | Rutinas top-level y de packages mediante `ALL_PROCEDURES`/`ALL_ARGUMENTS` | PDB, Data Pump, DBMS_XPLAN y permisos reales |
| Núcleo/DevOps/diagramas | Iniciada | Catálogo normalizado, comparación, progreso/cancelación y layout ER sin superposición | Despliegues controlados y catálogos extremos |

## Verificación realizada

- `build.ps1`: compilación completa correcta.
- El menú contextual se compila junto con `MainFrame` y el panel nativo.
- La prueba dirigida de URI y límites MongoDB compila correctamente.
- La ejecución Java sigue bloqueándose en este entorno incluso para pruebas estáticas; no se declara validación runtime.

## Siguiente trabajo

1. Incorporar bases y colecciones MongoDB al árbol principal sin etiquetarlas como tablas relacionales.
2. Probar operaciones nativas con roles de solo lectura, lectura/escritura, TLS y Atlas.
3. Añadir CRUD, agregaciones y Explain con límites y confirmaciones explícitas.
4. Continuar con comparación de tres vías, pruebas reales por motor y diagramas de más de 500 tablas.
