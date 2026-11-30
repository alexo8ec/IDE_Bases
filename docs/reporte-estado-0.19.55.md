# AdisDB 0.19.55 — Diagramas grandes, permisos y exportación

- Al cerrar un diagrama se cancelan el temporizador de generación, la lectura del catálogo y la carga de relaciones.
- La carga de claves foráneas usa una consulta agrupada para MySQL/MariaDB y SQL Server, reduciendo cientos de lecturas individuales.
- Los cambios de datos rechazados por permisos desactivan la edición y no vuelven a mostrar el mismo error automáticamente.
- El botón Exportar imagen… genera PNG al hacer clic; su flecha permite JPG y PDF.
- Los cambios pendientes quedan disponibles para descartarse sin cerrar la aplicación.
