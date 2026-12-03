# AdisDB — hoja maestra de ejecución

**Corte:** 0.19.116 · 3 de diciembre de 2026
**Fuente funcional detallada:** [ADISDB_PLATFORM_ROADMAP.md](ADISDB_PLATFORM_ROADMAP.md)  
**Estado verificable:** [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md)

Este documento conserva el orden de trabajo del proyecto. No convierte una maqueta, un mock o una prueba aislada en capacidad terminada.

## Prioridad actual

### Fase 1 — Estabilización del núcleo

**Estado: PARTIAL.** El catálogo, las conexiones auxiliares, la cancelación, los límites de operaciones y la protección de resultados están implementados. Falta ejecutar la matriz por versión, edición y permisos reales.

### Fase 2 — Database DevOps y migraciones

**Estado: PARTIAL.** Existen comparación base/repositorio, tres vías, artefactos `up.sql`/`down.sql`/`verify.sql`, sandbox H2, progreso, aprobación criptográficamente ligada al artefacto, bloqueo en el servicio de migraciones, una revisión final con selección de ambiente, perfiles persistentes sin secretos, elección de una conexión destino independiente, auditoría local y políticas diferenciadas por ambiente. Faltan laboratorios reales y la verificación efectiva de privilegios en cada servidor.

### Fase 3 — Laboratorios multimotor

**Estado: BLOCKED/PENDING.** Docker/Testcontainers y credenciales de laboratorio deben estar disponibles para verificar MySQL/MariaDB, PostgreSQL, SQL Server y Oracle con versiones y permisos documentados. H2 no representa esos motores.

### Fase 4 — Núcleo multimotor y transferencias

**Estado: PARTIAL.** La copia de tablas tiene políticas `STRICT`, `COMPATIBLE` y `BEST_EFFORT`, staging y traducción de defaults. Falta paridad completa de índices, triggers, rutinas, particiones, permisos y transferencias incrementales con checkpoints.

### Fase 5 — Automatización

**Estado: PENDING.** CLI profesional, MCP Server, CI/CD por ambiente, secretos externos y auditoría de despliegues.

### Fase 6 — Inteligencia y gobierno

**Estado: PARTIAL/PENDING.** Hay integración con proveedores de IA y diagnósticos existentes. Falta completar Impact Analyzer, Time Machine, Performance Advisor, Health Center, SQL Testing Studio y Data Pipeline Studio.

## Orden siguiente obligatorio

1. Ejecutar laboratorios reales por motor, versión, edición y permisos; registrar `VERIFIED`, `PARTIAL`, `BLOCKED` o `FAILED`.
2. Completar seguridad de distribución: firma verificable de manifiestos, downgrade protection y pruebas de actualización restringida.
3. Completar la paridad de transferencias y el despliegue controlado por ambiente.
4. Implementar CLI/MCP reutilizando servicios del núcleo sin depender de Swing.

## Reglas de continuidad

- No eliminar funcionalidades existentes ni modificar bases reales durante pruebas.
- No declarar una capacidad como terminada por compilar o por pasar un mock.
- Toda operación larga debe poder cancelarse, liberar recursos y conservar resultados anteriores sin presentarlos como actuales.
- Toda modificación de migración debe invalidar aprobaciones anteriores.
- No hacer `push` ni publicar remotamente sin autorización expresa.
