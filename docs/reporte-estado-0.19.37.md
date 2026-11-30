# Informe de estado de AdisDB 0.19.37

Fecha del informe: 30 de noviembre de 2026  
Versión de escritorio: **0.19.37** (pendiente de empaquetar tras este ajuste)  
Versión Android: **0.18.33**

## Resumen ejecutivo

AdisDB ya ofrece una base sólida como cliente de escritorio unificado: conexiones a varios motores, explorador de objetos con una organización inspirada en SQL Server, editor SQL, resultados editables cuando el motor lo permite, diseñador de esquemas y un flujo visual de Git. La interfaz también conserva el área de trabajo, permite ocultar y recuperar paneles y muestra un arranque guiado.

La principal diferencia frente a los IDE líderes no es la apariencia general, sino la profundidad específica de cada motor: administración avanzada, diseñadores, diagnóstico, asistentes de migración, planes de ejecución y extensiones. El siguiente paso debe priorizar capacidades nativas por motor sin sacrificar la experiencia unificada.

## Trabajo completado

### Interfaz y área de trabajo

- Explorador de objetos colapsable, fijable y redimensionable; el estado compacto mantiene una pestaña vertical discreta.
- La etiqueta compacta **Explorador de objetos** queda alineada cerca de la parte superior, con tipografía ligera y contraste moderado.
- Áreas de consulta y diseñadores en pestañas cerrables, con opción de crear otra área de trabajo.
- Inicio visual con progreso y estados de carga: recreación del área de trabajo, listado de conexiones, preferencias y explorador.
- Tema claro/oscuro persistente, iconos diferenciados por tipo de objeto y mensajes de error más explicativos.
- Confirmación al cerrar la aplicación y recuperación de borradores tras cierres inesperados.

### Explorador y operaciones de bases de datos

- Estructura de SQL Server con bases de datos, tablas, vistas, programación, seguridad, objetos de servidor, replicación, Always On, administración, agente y eventos.
- Categorías de tablas del sistema separadas de las tablas del usuario, evitando mezclar objetos internos con los creados por el usuario.
- Enumeración de tablas SQL Server basada en catálogos del motor, con soporte para `dbo.usuarios` y otros esquemas.
- Carpetas para procedimientos, funciones, desencadenadores, eventos, sinónimos, recursos externos, Service Broker y almacén de consultas.
- Crear bases de datos y tablas mediante formularios; edición de resultados con protección para consultas realmente no actualizables.
- Inserción de filas en tablas sin clave primaria cuando es seguro hacerlo; actualizaciones y eliminaciones exigen una clave identificable.

### Motores

- Conectores y consulta para SQL Server, PostgreSQL, MySQL/MariaDB, SQLite y otros controladores JDBC disponibles.
- Operaciones comunes unificadas: explorar esquemas, consultar, actualizar objetos y abrir resultados.
- Las diferencias del motor se muestran como capacidades informativas en lugar de ejecutar cambios no compatibles.

### Git y GitHub

- Panel visual con cambios, historial, ramas, consola, preparación, commit, pull, push, sincronización, stash y resolución de conflictos.
- Crear o clonar repositorios, seleccionar repositorio activo y abrir el proyecto en el área de trabajo.
- Autenticación GitHub mediante el flujo de dispositivo: el código aparece dentro de AdisDB y se copia al portapapeles; la cuenta queda conservada.
- Resumen de cuenta, host, protocolo, repositorio local, remoto `origin` y rama actual.
- Comprobación previa de GitHub CLI y mensajes amigables cuando falta autenticación o el CLI ya está instalado.

### Entrega y estabilidad

- Compilación Windows y paquetes multiplataforma publicados con artefactos estables y versionados.
- Manifiesto de actualización y reporte de publicación verificables.
- La última publicación comprobada fue 0.19.36 de escritorio y 0.18.33 de Android; este cambio visual requiere publicar 0.19.37.
- Las verificaciones de publicación se ejecutan; las pruebas automatizadas se omiten en el empaquetado actual y deben ampliarse antes de declarar compatibilidad total.

## Cobertura actual por motor

| Motor | Estado actual | Lo que falta para paridad profesional |
| --- | --- | --- |
| SQL Server | Es el motor con mayor profundidad visual y de catálogo; incluye la jerarquía estilo SSMS y edición de datos | SMO completo, Agente, Profiler/Extended Events, planes gráficos, backups/restores, Always On, replicación, seguridad avanzada e IntelliSense T-SQL |
| PostgreSQL | Conexión, consulta y objetos comunes | Roles y privilegios completos, extensiones, vacuum/analyze, replicación, pg_stat_activity, EXPLAIN visual, tipos avanzados y asistentes de migración |
| MySQL/MariaDB | Conexión, consulta, bases/tablas y operaciones comunes | Workbench-like modeler, usuarios/privilegios, replication, Performance Schema, eventos, rutinas, backups y diagnóstico específico |
| SQLite | Conexión a archivo, consulta y edición cuando el archivo/permisos lo permiten | Pragma/WAL, integridad, vistas virtuales, triggers avanzados, extensiones, bloqueo de archivo, importación/exportación y edición robusta con claves ocultas |
| JDBC genérico | Puede aprovechar consulta y metadata común del controlador | Matrices de capacidades por driver, tipos específicos, asistentes y validación de escritura por motor |

## Comparación con IDE de referencia

| Referencia | Ventaja que AdisDB debe alcanzar |
| --- | --- |
| SQL Server Management Studio | Fidelidad de todos los nodos SSMS, SMO, administración de instancia, seguridad, Agent, Profiler, planes, backups y asistentes nativos |
| Azure Data Studio / extensiones de VS Code | Notebooks, extensiones, integración cloud, perfiles de conexión, resultados modernos y API de extensiones |
| DataGrip | Navegación semántica, autocompletado profundo, inspecciones, refactorización, diagramas y comparación de esquemas |
| DBeaver | Cobertura de drivers, SSH/proxy/cloud, transferencia masiva, ER diagrams, importación/exportación y plugins |
| pgAdmin | Administración PostgreSQL de primer nivel, mantenimiento, roles, extensiones, replicación y Explain |
| MySQL Workbench | Modelado MySQL, Performance Schema, administración de servidor, migración y replicación |
| SQLiteStudio / DB Browser | Herramientas SQLite específicas, WAL, pragmas, extensiones, importación y exportación controlada |
| TablePlus / HeidiSQL / Navicat | Respuesta inmediata, edición de datos refinada, sincronización, transferencia y asistentes de producción |

## Brechas y hoja de ruta recomendada

1. **Administración nativa por motor.** Completar SQL Server SMO/Agent/Always On; PostgreSQL roles, extensiones y mantenimiento; MySQL/MariaDB replicación y rendimiento; SQLite pragmas, WAL y extensiones.
2. **Metadatos y diseñadores.** Diseñadores de tablas, vistas, procedimientos, funciones, permisos, índices, claves y relaciones con validación real del motor.
3. **Editor SQL avanzado.** IntelliSense semántico, formateador por dialecto, navegación a objetos, errores en línea, Explain/plan visual y notebooks.
4. **Diagramas y migraciones.** ERD completo, comparación de esquemas, scripts de migración, historial de cambios y rollback guiado.
5. **Datos a escala.** Paginación estable, edición por lotes, importación/exportación CSV/JSON, conflictos, transacciones y operaciones masivas con progreso.
6. **Git colaborativo.** Pull requests, revisión de código, etiquetas, releases, issues, credenciales SSH, proxies y recuperación de autenticación sin salir de AdisDB.
7. **Operación y nube.** Backups/restores probados, monitoreo, logs, métricas, conexiones cloud, túneles SSH y perfiles seguros por entorno.
8. **Calidad del producto.** Pruebas de integración por motor, pruebas UI de docking/temas, accesibilidad, localización completa, telemetría opt-in, rendimiento con catálogos grandes y firma de instaladores.

## Conclusión

AdisDB está en una fase funcional y diferenciada por su experiencia unificada y visual. Para competir de forma directa con cada IDE mundial debe conservar esta base y añadir profundidad específica por motor, no solamente más carpetas en el explorador. La prioridad inmediata es convertir cada carpeta en una operación real, medible y probada contra una instancia de ese motor.
