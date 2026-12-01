# Informe de estado de AdisDB 0.19.78

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilado y listo para publicación de Windows  
**Paquete:** [AdisDB-win64.zip](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/AdisDB-win64.zip)  
**Manifiesto:** [dist/update-manifest.json](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/update-manifest.json)

Este informe documenta la optimización de relaciones en diagramas grandes y el estado acumulado del catálogo multímotor. La publicación remota queda pendiente de conectividad con GitHub.

## Avance comprobable

| Área | Estado en 0.19.78 | Evidencia | Pendiente |
|---|---|---|---|
| Diagramas ER grandes | Parcial | `DiagramLayout` mantiene tarjetas sin superposición; PostgreSQL y Oracle leen claves foráneas mediante una consulta nativa por esquema | Navegación/zoom y validación contra servidores reales con cientos de tablas |
| MongoDB en el explorador | Parcial | Las bases se leen del catálogo y cada base muestra **Colecciones**; no se presentan como tablas relacionales | Roles, TLS, CRUD, agregaciones, Explain y pruebas reales |
| Database DevOps | Iniciada | Progreso, cancelación y divisor estable mantienen visible la tabla de cambios y las pestañas de revisión | Despliegue controlado y sandbox de `verify.sql` |
| PostgreSQL | Iniciada | Rutinas nativas y consulta de claves foráneas en `information_schema` | RLS, publicaciones, mantenimiento y permisos reales |
| Oracle | Iniciada | Rutinas nativas y consulta de relaciones en `ALL_CONSTRAINTS`/`ALL_CONS_COLUMNS` | PDB, Data Pump, DBMS_XPLAN y permisos reales |

## Verificación realizada

- `build.ps1`: compilación completa correcta.
- Las 126 fuentes de prueba compilan contra el paquete principal.
- `ForeignKeyDefinitionTest` verifica la selección de catálogos nativos de PostgreSQL y Oracle.
- La versión, el paquete versionado, el paquete estable y el SHA-256 del manifiesto son coherentes.
- Las pruebas runtime que abren ventanas o requieren una JVM estable siguen pendientes en este entorno; no se presentan como aprobadas sin esa evidencia.

## Siguiente trabajo

1. Probar las consultas nativas de relaciones con PostgreSQL y Oracle reales y permisos mínimos.
2. Añadir navegación y zoom de diagramas con más de 500 tablas sin cargar todas las relaciones en el hilo de interfaz.
3. Completar operaciones documentales MongoDB y pruebas de roles/TLS.
4. Integrar la comparación de tres vías con despliegue controlado y recuperación.
