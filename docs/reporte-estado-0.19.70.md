# Informe de estado de AdisDB 0.19.70

**Corte documentado:** 30 de noviembre de 2026  
**Estado:** compilado y publicado para Windows  
**Paquete:** [AdisDB-win64.zip](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/AdisDB-win64.zip)  
**Manifiesto:** [dist/update-manifest.json](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/update-manifest.json)

Este informe reemplaza al reporte 0.19.69 (que a su vez reemplazó al 0.19.59). Describe únicamente capacidades que tienen código identificable y separa lo verificado de lo que todavía necesita pruebas contra servidores reales.

## Avance comprobable por fase

| Fase | Estado en 0.19.70 | Qué existe hoy | Qué falta para cerrarla |
|---|---|---|---|
| Núcleo y catálogo | Iniciada | Catálogo normalizado, snapshots inmutables, huella SHA-256, capacidades, advertencias, lectura adaptativa y caché por sesión de 15 segundos | Versiones, ediciones y permisos efectivos por conexión; dependencias de vistas, funciones y procedimientos |
| Base ↔ repositorio | Iniciada | Comparación de tablas, columnas, claves e índices; paquetes `up.sql`, `down.sql`, `verify.sql` y `metadata.json` | Normalización completa por dialecto, esquemas calificados y pruebas con proyectos reales |
| Comparación de tres vías | Iniciada | Comparación base conectada, `HEAD` y espacio local; pestaña visual con tres fuentes y resolución explícita aplicada al SQL revisable | Integrar confirmación final al despliegue controlado |
| Diagramas ER | Iniciada | Distribución por alturas reales; se verificaron 901 tarjetas sin intersecciones; reorganización por lotes | Auto-organización avanzada, navegación y rendimiento para bases de más de 500 tablas |
| Entrega y licenciamiento | Iniciada | Centro de notificaciones, detalle de actualización, licencia visible y carga de licencia; temas claro/oscuro y botones legibles | Prueba de actualización completa por sistema operativo, firma del manifiesto y preferencias editoriales |
| Migraciones | Iniciada | Descubrimiento de migraciones por carpeta o formato plano, dependencias, checksum, cancelación y rollback revisable | Sandbox real para `verify.sql`, dependencias completas y pruebas por permisos |

## Mejoras entregadas en esta versión

### Interfaz y acciones

- Los botones normales, enfocados y deshabilitados conservan texto legible en los temas claro y oscuro; ya no dependen de pasar el mouse para recuperar el contraste.
- El botón principal de actualización queda identificado como acción predeterminada del diálogo.
- El agrupamiento visual de conexiones conserva cada sesión independiente y muestra el motor con su cantidad.
- El estado inferior mantiene el total de conexiones y el acceso a actualización sin mezclarlo con el explorador.

### Catálogo y rendimiento

- Las lecturas de catálogo grande evitan una consulta por tabla cuando el modo adaptativo no puede recuperar relaciones detalladas.
- Los snapshots se reutilizan por sesión durante 15 segundos y se invalidan de forma explícita al solicitar una comparación nueva.
- La lectura no modifica datos ni almacena filas de usuario.

### Database DevOps y Git

- El repositorio se lee como objetos normalizados para comparar la base contra archivos versionados.
- La comparación de tres vías clasifica cambios de base, `HEAD`, espacio de trabajo y conflictos.
- La pestaña **Tres vías** muestra base conectada, repositorio/`HEAD` y espacio local lado a lado.
- La revisión permite registrar el origen elegido por objeto sin ejecutar SQL ni modificar Git.
- El generador de migraciones respeta el origen elegido: repositorio/local aportan su DDL, base genera una resolución sin DDL y los conflictos sin resolver quedan excluidos.
- `metadata.json` registra las resoluciones de tres vías para auditoría y revisión posterior.
- Las migraciones se generan como artefactos revisables; los `DROP` y conflictos no se ejecutan automáticamente.

## Verificación realizada

- `build.ps1`: compilación completa correcta.
- `MetadataCatalogTest`: identidad, capacidades, huella e inmutabilidad.
- `MetadataCatalogCacheTest`: TTL, identidad de snapshot e invalidación explícita.
- `DiagramLayoutTest`: distribución sin intersecciones para el escenario grande.
- `ThreeWaySchemaDiffTest`: clasificación de cambios y conflictos.
- `ButtonContrastTest`: contrato de colores incluido para foco y deshabilitado; requiere sesión gráfica para validación visual y no se declara aprobado por ejecución headless.
- Compilación de la nueva vista `ThreeWayReviewPanel` integrada en Database DevOps.
- Compilación de la aplicación 0.19.70 con la integración de resoluciones en el generador.

La validación contra instancias reales de cada versión, edición y matriz de permisos todavía no está cerrada. En particular, PostgreSQL, MongoDB y Oracle conservan adaptadores parciales; SQL Server todavía requiere administración avanzada.

## Pendientes prioritarios

1. Completar adaptadores específicos y pruebas reales de PostgreSQL, MongoDB y Oracle.
2. Integrar la confirmación final de la resolución con despliegues controlados por ambiente.
3. Mejorar auto-organización, navegación y cancelación de diagramas de más de 500 tablas.
4. Ejecutar matrices reales de versión, edición y permisos por motor.
5. Completar administración avanzada de SQL Server.
6. Añadir CI/CD real con despliegues controlados, secretos externos y auditoría.
7. Mejorar autocompletado, refactorización e inspecciones SQL por dialecto.
8. Ampliar pruebas de concurrencia, cancelación, recuperación y actualización.

Estos pendientes también están reflejados en [ADISDB_PLATFORM_ROADMAP.md](../ADISDB_PLATFORM_ROADMAP.md) y en la [matriz de capacidades](DATABASE_ENGINE_CAPABILITIES.md).
