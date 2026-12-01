# Informe de estado de AdisDB 0.19.72

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilado y publicado para Windows  
**Paquete:** [AdisDB-win64.zip](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/AdisDB-win64.zip)  
**Manifiesto:** [dist/update-manifest.json](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/update-manifest.json)

Este informe reemplaza al reporte 0.19.71. Describe capacidades con código identificable y separa lo verificado de lo que todavía necesita pruebas contra servidores reales.

## Avance comprobable por fase

| Fase | Estado en 0.19.72 | Qué existe hoy | Qué falta para cerrarla |
|---|---|---|---|
| Núcleo y catálogo | Iniciada | Catálogo normalizado, snapshots inmutables, huella SHA-256, capacidades, advertencias, lectura adaptativa, caché de 15 segundos y cancelación por interrupción | Versiones, ediciones y permisos efectivos por conexión; dependencias de vistas, funciones y procedimientos |
| Base ↔ repositorio | Iniciada | Comparación de tablas, columnas, claves e índices; paquetes `up.sql`, `down.sql`, `verify.sql` y `metadata.json` | Normalización completa por dialecto, esquemas calificados y pruebas con proyectos reales |
| Comparación de tres vías | Iniciada | Comparación base conectada, `HEAD` y espacio local; revisión visual y resolución explícita aplicada al SQL revisable | Integrar confirmación final al despliegue controlado |
| Database DevOps | Iniciada | Barra de progreso, cancelación visible, conservación de resultados anteriores y tabla de cambios siempre visible junto a SQL, rollback y tres vías | Cancelación durante operaciones JDBC no cooperativas, paginación/virtualización para catálogos extremos y ejecución controlada por ambiente |
| Diagramas ER | Iniciada | Distribución por alturas reales; se verificaron 901 tarjetas sin intersecciones; reorganización por lotes | Auto-organización avanzada, navegación y rendimiento para bases de más de 500 tablas |
| Entrega y licenciamiento | Iniciada | Centro de notificaciones, detalle de actualización, licencia visible y carga de licencia; temas claro/oscuro y botones legibles | Prueba de actualización completa por sistema operativo, firma del manifiesto y preferencias editoriales |
| Migraciones | Iniciada | Descubrimiento por carpeta o formato plano, dependencias, checksum, cancelación y rollback revisable | Sandbox real para `verify.sql`, dependencias completas y pruebas por permisos |

## Mejoras entregadas en esta versión

- La lectura de Database DevOps muestra progreso y un botón **Cancelar** en la misma línea.
- La cancelación interrumpe la tarea, solicita la cancelación de la sesión JDBC y conserva la comparación anterior; no obliga a cerrar AdisDB.
- `SchemaMetadataReader` y `MetadataCatalog` comprueban la interrupción durante el recorrido de tablas y columnas, evitando seguir construyendo snapshots grandes cuando la tarea ya fue cancelada.
- La tabla de cambios continúa visible mediante el área dividida y conserva casillas, selección de fila y acciones de migración.

## Verificación realizada

- `build.ps1`: compilación completa correcta.
- Compilación dirigida de `MetadataCatalogCancellationTest`: correcta.
- La ejecución automática de pruebas Java queda pendiente de una sesión de ejecución estable del entorno; no se presenta como aprobada por ejecución.
- La validación contra instancias reales de cada versión, edición y matriz de permisos todavía no está cerrada.

## Pendientes prioritarios

1. Completar adaptadores específicos y pruebas reales de PostgreSQL, MongoDB y Oracle.
2. Integrar la confirmación final de la resolución con despliegues controlados por ambiente.
3. Añadir paginación/virtualización y recuperación para comparaciones de catálogos muy grandes.
4. Mejorar auto-organización, navegación y cancelación de diagramas de más de 500 tablas.
5. Ejecutar matrices reales de versión, edición y permisos por motor.
6. Completar administración avanzada de SQL Server.
7. Añadir CI/CD real con despliegues controlados, secretos externos y auditoría.
8. Mejorar autocompletado, refactorización e inspecciones SQL por dialecto.

Estos pendientes también están reflejados en [ADISDB_PLATFORM_ROADMAP.md](../ADISDB_PLATFORM_ROADMAP.md) y en la [matriz de capacidades](DATABASE_ENGINE_CAPABILITIES.md).
