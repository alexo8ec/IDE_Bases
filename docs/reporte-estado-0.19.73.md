# Informe de estado de AdisDB 0.19.73

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilado y publicado para Windows  
**Paquete:** [AdisDB-win64.zip](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/AdisDB-win64.zip)  
**Manifiesto:** [dist/update-manifest.json](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/update-manifest.json)

Este informe reemplaza al reporte 0.19.72. Describe capacidades con código identificable y separa lo verificado de lo que todavía necesita pruebas contra servidores reales.

## Avance comprobable por fase

| Fase | Estado en 0.19.73 | Qué existe hoy | Qué falta para cerrarla |
|---|---|---|---|
| Núcleo y catálogo | Iniciada | Catálogo normalizado, snapshots inmutables, huella SHA-256, capacidades, advertencias, lectura adaptativa, caché de 15 segundos y cancelación por interrupción | Versiones, ediciones y permisos efectivos por conexión; dependencias de vistas, funciones y procedimientos |
| Base ↔ repositorio | Iniciada | Comparación de tablas, columnas, claves e índices; paquetes `up.sql`, `down.sql`, `verify.sql` y `metadata.json` | Normalización completa por dialecto, esquemas calificados y pruebas con proyectos reales |
| Comparación de tres vías | Iniciada | Comparación base conectada, `HEAD` y espacio local; revisión visual y resolución explícita aplicada al SQL revisable | Integrar confirmación final al despliegue controlado |
| Adaptadores PostgreSQL | Iniciada | Selección de base con permiso `CONNECT`, objetos nativos y rutinas desde `pg_proc` con argumentos de identidad | RLS, publicaciones, mantenimiento y matriz real de versiones/permisos |
| Database DevOps | Iniciada | Barra de progreso, cancelación visible, conservación de resultados anteriores y tabla de cambios siempre visible junto a SQL, rollback y tres vías | Cancelación durante operaciones JDBC no cooperativas, paginación/virtualización para catálogos extremos y ejecución controlada por ambiente |
| Diagramas ER | Iniciada | Distribución por alturas reales; se verificaron 901 tarjetas sin intersecciones; reorganización por lotes | Auto-organización avanzada, navegación y rendimiento para bases de más de 500 tablas |
| Entrega y licenciamiento | Iniciada | Centro de notificaciones, detalle de actualización, licencia visible y carga de licencia; temas claro/oscuro y botones legibles | Prueba de actualización completa por sistema operativo, firma del manifiesto y preferencias editoriales |

## Mejoras entregadas en esta versión

- `SchemaObjectLister` añade un adaptador PostgreSQL nativo para funciones y procedimientos, con filtro de esquema y exclusión de catálogos del sistema cuando no se selecciona un esquema.
- La firma de argumentos se obtiene con `pg_get_function_identity_arguments`, permitiendo distinguir rutinas sobrecargadas durante la revisión.
- `MainFrame` utiliza este adaptador para el árbol de objetos PostgreSQL y conserva la ruta JDBC genérica para los demás motores.
- Se añadió `PostgresRoutineAdapterTest` para verificar el SQL generado y sus filtros.

## Verificación realizada

- `build.ps1`: compilación completa correcta.
- Compilación dirigida de `PostgresRoutineAdapterTest`: correcta.
- La ejecución de Java en este entorno no finaliza de forma estable incluso para pruebas estáticas; por eso no se declara una ejecución runtime aprobada.
- La validación contra PostgreSQL real, sus versiones, extensiones y permisos todavía está pendiente.

## Pendientes prioritarios

1. Completar RLS, publicaciones y mantenimiento específicos de PostgreSQL, y ejecutar pruebas reales por permisos.
2. Completar adaptadores específicos de MongoDB y Oracle.
3. Integrar la confirmación final de la resolución con despliegues controlados por ambiente.
4. Añadir paginación/virtualización y recuperación para comparaciones de catálogos muy grandes.
5. Mejorar auto-organización, navegación y cancelación de diagramas de más de 500 tablas.
6. Completar administración avanzada de SQL Server.
7. Añadir CI/CD real con despliegues controlados, secretos externos y auditoría.

Estos pendientes también están reflejados en [ADISDB_PLATFORM_ROADMAP.md](../ADISDB_PLATFORM_ROADMAP.md) y en la [matriz de capacidades](DATABASE_ENGINE_CAPABILITIES.md).
