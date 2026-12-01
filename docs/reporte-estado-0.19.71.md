# Informe de estado de AdisDB 0.19.71

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilado y publicado para Windows  
**Paquete:** [AdisDB-win64.zip](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/AdisDB-win64.zip)  
**Manifiesto:** [dist/update-manifest.json](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/update-manifest.json)

Este informe reemplaza al reporte 0.19.70. Describe capacidades con código identificable y separa lo verificado de lo que todavía necesita pruebas contra servidores reales.

## Avance comprobable por fase

| Fase | Estado en 0.19.71 | Qué existe hoy | Qué falta para cerrarla |
|---|---|---|---|
| Núcleo y catálogo | Iniciada | Catálogo normalizado, snapshots inmutables, huella SHA-256, capacidades, advertencias, lectura adaptativa y caché por sesión de 15 segundos | Versiones, ediciones y permisos efectivos por conexión; dependencias de vistas, funciones y procedimientos |
| Base ↔ repositorio | Iniciada | Comparación de tablas, columnas, claves e índices; paquetes `up.sql`, `down.sql`, `verify.sql` y `metadata.json` | Normalización completa por dialecto, esquemas calificados y pruebas con proyectos reales |
| Comparación de tres vías | Iniciada | Comparación base conectada, `HEAD` y espacio local; pestaña visual con tres fuentes y resolución explícita aplicada al SQL revisable | Integrar confirmación final al despliegue controlado |
| Database DevOps | Iniciada | Barra de progreso indeterminada durante la lectura, resultados conservados durante el refresco, tabla de cambios siempre visible y área dividida para SQL, rollback y tres vías | Cancelación de lectura, paginación/virtualización para catálogos extremos y ejecución controlada por ambiente |
| Diagramas ER | Iniciada | Distribución por alturas reales; se verificaron 901 tarjetas sin intersecciones; reorganización por lotes | Auto-organización avanzada, navegación y rendimiento para bases de más de 500 tablas |
| Entrega y licenciamiento | Iniciada | Centro de notificaciones, detalle de actualización, licencia visible y carga de licencia; temas claro/oscuro y botones legibles | Prueba de actualización completa por sistema operativo, firma del manifiesto y preferencias editoriales |
| Migraciones | Iniciada | Descubrimiento de migraciones por carpeta o formato plano, dependencias, checksum, cancelación y rollback revisable | Sandbox real para `verify.sql`, dependencias completas y pruebas por permisos |

## Mejoras entregadas en esta versión

- Database DevOps informa “Leyendo catálogo y repositorio…” con una barra de progreso visible; no deja la pantalla en blanco ni borra una comparación anterior mientras se actualiza.
- La tabla de cambios tiene una columna **Seleccionar**, una guía de uso y una fila seleccionada inicialmente para mostrar la migración propuesta.
- El área de trabajo queda dividida entre cambios detectados y las pestañas **Migración**, **Rollback** y **Tres vías**, por lo que las casillas y acciones no desaparecen al cargar el resultado.
- El contador de cambios seleccionados se mantiene junto a las acciones **Copiar SQL** y **Diseñar migración**.
- Se conserva la resolución de tres vías: repositorio/local aportan su DDL, base genera una resolución sin DDL y los conflictos no resueltos no se incluyen.

## Verificación realizada

- `build.ps1`: compilación completa correcta; el artefacto incluye la nueva vista de Database DevOps.
- Las pruebas existentes de catálogo, caché, layout, comparación de tres vías y contraste de botones permanecen compilables.
- La ejecución contra instancias reales de cada versión, edición y matriz de permisos todavía no está cerrada. PostgreSQL, MongoDB y Oracle conservan adaptadores parciales; SQL Server todavía requiere administración avanzada.

## Pendientes prioritarios

1. Completar adaptadores específicos y pruebas reales de PostgreSQL, MongoDB y Oracle.
2. Integrar la confirmación final de la resolución con despliegues controlados por ambiente.
3. Añadir cancelación, paginación/virtualización y recuperación para comparaciones de catálogos muy grandes.
4. Mejorar auto-organización, navegación y cancelación de diagramas de más de 500 tablas.
5. Ejecutar matrices reales de versión, edición y permisos por motor.
6. Completar administración avanzada de SQL Server.
7. Añadir CI/CD real con despliegues controlados, secretos externos y auditoría.
8. Mejorar autocompletado, refactorización e inspecciones SQL por dialecto.

Estos pendientes también están reflejados en [ADISDB_PLATFORM_ROADMAP.md](../ADISDB_PLATFORM_ROADMAP.md) y en la [matriz de capacidades](DATABASE_ENGINE_CAPABILITIES.md).
