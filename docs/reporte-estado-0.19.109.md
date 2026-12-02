# Informe de estado de AdisDB 0.19.109

**Corte:** 2 de diciembre de 2026  
**Estado:** mejora de observabilidad de Database DevOps compilada; publicación Git pendiente del usuario  
**Entrega:** progreso visible por fases durante la comparación de catálogo y repositorio.

## Corrección aplicada

- Database DevOps ahora muestra porcentaje y fase activa mientras trabaja: lectura del catálogo, repositorio local, esquema comprometido (`HEAD`), comparación de objetos y preparación final.
- La barra inicia en modo indeterminado durante la conexión y pasa a porcentaje cuando el catálogo ya está disponible.
- El registro de operaciones en segundo plano conserva la fase actual para que el panel de operaciones pueda distinguir espera, lectura y comparación.
- Cancelación, límite de tiempo, cierre de la sesión auxiliar y conservación de la última comparación válida siguen activos.

## Verificación

- `build.ps1`: OK con JDK 17.
- `DatabaseDevOpsPanelTest`: OK.
- `BackgroundOperationsTest`: OK.
- `ManagedConnectionTest`: OK.
- `VersionHistoryTest`: OK.
- La batería completa requiere una sesión Windows interactiva para las pruebas que dependen de servidor local de IA y portapapeles; no se presenta como aprobada por esta ejecución.

## Artefacto entregable

- Paquete: `dist/AdisDB-0.19.109-win64.zip`
- Tamaño: 39.791.781 bytes
- SHA-256: `72a12e86d05e36a7020a1a16c07b61941dec426ac84861f79a17eebd23820420`
- Manifiesto: `dist/update-manifest.json` actualizado a 0.19.109.

## Pendientes reales

- Ejecutar laboratorios reales por versión y permisos para MySQL/MariaDB, PostgreSQL, SQL Server, Oracle, SQLite y H2.
- Completar la paridad de transferencias multimotor: índices, triggers, rutinas, particiones, permisos y diferencias de datos con checkpoints.
- Exponer el estado de cobertura y permisos en CLI/MCP y persistir un diagnóstico local opcional por fase y duración.
- Añadir pruebas de cancelación contra controladores JDBC que bloqueen llamadas de metadatos y una prueba de interfaz que verifique el cambio de indeterminado a porcentaje.
- Completar la revisión de seguridad de distribución y publicar el ZIP y `update-manifest.json` en el remoto para que el actualizador lo ofrezca.

No se hizo `commit` ni `push` automáticamente.
