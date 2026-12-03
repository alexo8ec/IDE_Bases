# AdisDB — estado de implementación

**Versión actual:** 0.19.113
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
- Validación en el flujo de migraciones: los artefactos marcados por Database DevOps se rechazan si falta la aprobación, cambia el hash o no coincide el motor de destino; las migraciones antiguas mantienen compatibilidad.
- Revisión final de despliegue: antes de ejecutar se muestra destino, motor, migraciones y controles de aprobación; la ejecución solo comienza con el botón explícito de aplicar.
- Auditoría local del despliegue: registra `MIGRATION_APPLY` con resultado y huella de versiones, sin persistir SQL, datos ni credenciales.
- Promoción controlada: la revisión final exige seleccionar `laboratorio`, `staging` o `produccion`, confirmar el ambiente y registra esa decisión.
- Actualización desde manifiesto con hash SHA-256, centro de notificaciones, licencia visible y documentación de release.

## Parcial

- Database DevOps todavía no enlaza automáticamente cada ambiente con una conexión destino independiente; la selección explícita, el bloqueo de seguridad y la auditoría local ya están integrados.
- Catálogos nativos de varios motores tienen contratos y mocks, pero falta validación por versión, edición y permisos reales.
- MongoDB tiene exploración MQL; escritura controlada, `explain` y comparación documental avanzada siguen pendientes.
- CLI, MCP, CI/CD, Impact Analyzer, Time Machine, Performance Advisor, Health Center y SQL Testing Studio no están completos.

## Bloqueado por entorno externo

- Laboratorios reales MySQL/MariaDB, PostgreSQL, SQL Server y Oracle: requieren Docker/Testcontainers, controladores, versiones y credenciales aisladas.
- Batería integral con IA local, portapapeles y pruebas gráficas: requiere una sesión Windows interactiva.
- Firma pública del manifiesto: requiere certificado/autoridad de firma legítimos.

## Verificación de 0.19.113

- Compilación dirigida de todas las fuentes con JDK 17: OK. `build.ps1` no devolvió control en esta sesión por el bloqueo de archivos de OneDrive durante la limpieza de `build/classes`; el JAR y el paquete se regeneraron con las clases verificadas.
- `MigrationApprovalServiceTest`: fuente añadida y compilación dirigida completada; la ejecución H2/JDBC no devolvió control en el entorno actual y queda pendiente de repetir interactivamente.
- Paquete: `dist/AdisDB-0.19.113-win64.zip`.
- Tamaño: 39.805.283 bytes. SHA-256: `b5edef7ffbfb414abd7d502dcb5ce0050f17afe762ec026afaa84bfcee608af2`.

## Próxima tarea exacta

Enlazar cada ambiente con una conexión destino independiente y aplicar políticas de promoción por ambiente.
