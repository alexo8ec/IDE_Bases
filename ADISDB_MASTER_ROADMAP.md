# AdisDB — hoja maestra de ejecución

**Corte:** 0.19.129 en pruebas locales, con paquetes de referencia 0.19.123 en `dist` · 4 de diciembre de 2026
**Fuente funcional detallada:** [ADISDB_PLATFORM_ROADMAP.md](ADISDB_PLATFORM_ROADMAP.md)  
**Estado verificable:** [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md)

**Auditoría más reciente:** [docs/AUDIT-0.19.118-2026-12-03.md](docs/AUDIT-0.19.118-2026-12-03.md). El build también puede salir de OneDrive mediante `build.ps1 -BuildRoot <ruta>` o `ADISDB_BUILD_DIR`; Docker sigue bloqueado cuando el runtime no está instalado.

Este documento conserva el orden de trabajo del proyecto. No convierte una maqueta, un mock o una prueba aislada en capacidad terminada.

## Prioridad actual

### Fase 1 — Estabilización del núcleo

**Estado: PARTIAL.** El catálogo, las conexiones auxiliares, la cancelación, los límites de operaciones y la protección de resultados están implementados. El explorador permite recuperar el perfil interrumpido con Actualizar y mantiene abiertas las demás sesiones. Falta ejecutar la matriz por versión, edición y permisos reales.

### Fase 2 — Database DevOps y migraciones

**Estado: PARTIAL.** Existen comparación base/repositorio, tres vías, artefactos `up.sql`/`down.sql`/`verify.sql`, sandbox H2/SQLite, proveedores Docker Compose para MySQL/MariaDB/PostgreSQL/SQL Server/Oracle, progreso, aprobación criptográficamente ligada al artefacto, bloqueo en el servicio de migraciones, una revisión final con selección de ambiente, perfiles persistentes sin secretos, elección de una conexión destino independiente, auditoría local y políticas diferenciadas por ambiente. Faltan ejecutar laboratorios reales y verificar privilegios efectivos en cada servidor.

### Fase 3 — Laboratorios multimotor

**Estado: PARTIAL/BLOCKED.** Los proveedores Docker para MySQL/MariaDB, PostgreSQL, SQL Server y Oracle usan una plantilla dentro del paquete, puertos locales asignados en cada ejecución y controladores preparados antes del arranque. SQLite y H2 usan destinos temporales locales. MariaDB 10.4.32 pasó una prueba nativa del servicio en una instancia temporal. Docker sigue bloqueado en esta máquina. El flujo de GitHub Actions permite verificar los cinco motores de forma independiente.

### Fase 4 — Núcleo multimotor y transferencias

**Estado: PARTIAL.** La copia de tablas tiene políticas `STRICT`, `COMPATIBLE` y `BEST_EFFORT`, staging, traducción de defaults, claves foráneas compatibles e índices ordinarios. La misma familia conserva índices parciales y funcionales en SQLite y prefijos BTREE en MySQL/MariaDB. PostgreSQL y SQL Server disponen de rutas nativas para índices especializados. La copia incorpora CHECK compatibles y los borradores MySQL/MariaDB remapean referencias estáticas y SQL dinámico literal. Quedan por comprobar el circuito completo de SQL Server por JDBC y las variantes de índices físicos avanzados, triggers, particiones, permisos y transferencias incrementales.

### Fase 5 — Automatización

**Estado: PARTIAL.** La CLI de migraciones prevalida, comprueba aprobaciones y ejecuta en laboratorios aislados. GitHub Actions añade un control automatizado. La promoción por CLI y GitHub Actions vincula ambiente, destino, aprobaciones y credenciales externas. Quedan pendientes un ensayo de staging con TLS, los controles del repositorio para producción y MCP Server.

### Fase 6 — Inteligencia y gobierno

**Estado: PARTIAL/PENDING.** Hay integración con proveedores de IA e inspecciones de alias, CTE, columnas de catálogo y comparaciones numéricas evidentes. Falta completar Impact Analyzer, Time Machine, Performance Advisor, Health Center, SQL Testing Studio y Data Pipeline Studio.

## Orden siguiente obligatorio

1. Ejecutar los proveedores Docker por motor, versión, edición y permisos; registrar `VERIFIED`, `PARTIAL`, `BLOCKED` o `FAILED`.
2. Completar seguridad de distribución con firma verificable, caducidad, estado de confianza persistente y pruebas de actualización restringida. Ya se comprueban tamaño, SHA-256 y versión mínima instalada. [Evaluación del modelo de TUF](docs/signing.md#autenticidad-del-manifiesto).
3. Completar la paridad de transferencias y el despliegue controlado por ambiente.
4. Implementar CLI/MCP reutilizando servicios del núcleo sin depender de Swing.

## Reglas de continuidad

- No eliminar funcionalidades existentes ni modificar bases reales durante pruebas.
- No declarar una capacidad como terminada por compilar o por pasar un mock.
- Toda operación larga debe poder cancelarse, liberar recursos y conservar resultados anteriores sin presentarlos como actuales.
- Toda modificación de migración debe invalidar aprobaciones anteriores.
- No hacer `push` ni publicar remotamente sin autorización expresa.
