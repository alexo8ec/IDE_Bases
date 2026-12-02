# AdisDB — estado de implementación

**Versión actual:** 0.19.112  
**Fecha:** 2 de diciembre de 2026  
**Estado del repositorio:** cambios locales preparados; no se hizo `push`.

## Entregado y verificable en código

- Catálogo JDBC normalizado con identidad, capacidades, cobertura, dependencias y huella estructural.
- Lecturas de Database DevOps en segundo plano con conexión auxiliar, progreso por fases, cancelación, timeout y preservación de resultados anteriores.
- Comparación base/repositorio/tres vías con resoluciones explícitas y artefactos revisables.
- Copia multimotor de tablas con traducción de tipos/defaults, políticas de compatibilidad y staging seguro.
- Sandbox aislado con evidencia, verificación, limpieza compensatoria y proveedor H2 en memoria.
- Prevalidación del artefacto: `up.sql` y `verify.sql` obligatorios; `down.sql` opcional.
- Aprobación de migración mediante `approval.json`, ligada a los hashes de los archivos, motor, destino aislado, ejecución del proveedor y huellas estructurales.
- Actualización desde manifiesto con hash SHA-256, centro de notificaciones, licencia visible y documentación de release.

## Parcial

- Database DevOps todavía no aplica automáticamente una migración aprobada; la aprobación solo queda registrada y debe consumirse en una revisión final.
- Catálogos nativos de varios motores tienen contratos y mocks, pero falta validación por versión, edición y permisos reales.
- MongoDB tiene exploración MQL; escritura controlada, `explain` y comparación documental avanzada siguen pendientes.
- CLI, MCP, CI/CD, Impact Analyzer, Time Machine, Performance Advisor, Health Center y SQL Testing Studio no están completos.

## Bloqueado por entorno externo

- Laboratorios reales MySQL/MariaDB, PostgreSQL, SQL Server y Oracle: requieren Docker/Testcontainers, controladores, versiones y credenciales aisladas.
- Batería integral con IA local, portapapeles y pruebas gráficas: requiere una sesión Windows interactiva.
- Firma pública del manifiesto: requiere certificado/autoridad de firma legítimos.

## Verificación de 0.19.112

- `build.ps1`: OK con JDK 17.
- `MigrationApprovalServiceTest`: fuente añadida y compilación dirigida completada; la ejecución H2/JDBC no devolvió control en el entorno actual y queda pendiente de repetir interactivamente.
- Paquete: `dist/AdisDB-0.19.112-win64.zip`.
- SHA-256: `fa18ae988ce08b7d006c0a8eb919be0edbc2a7c7ed491a8c42852993a4d3fe94`.

## Próxima tarea exacta

Implementar la lectura y validación de `approval.json` en el flujo final de despliegue, rechazando si falta, si el hash del artefacto cambió o si el motor/destino ya no coincide con la evidencia aprobada.
