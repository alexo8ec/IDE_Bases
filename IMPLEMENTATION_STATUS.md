# AdisDB — estado de implementación

**Versión actual:** 0.19.118
**Fecha:** 3 de diciembre de 2026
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
- Destino independiente durante la promoción: la revisión final enumera las sesiones JDBC abiertas, permite elegir una conexión distinta de la fuente y vuelve a validar el plan contra ese destino antes de ejecutar.
- Perfiles por ambiente: `MigrationEnvironmentStore` guarda solo el identificador del perfil elegido; la revisión final verifica el vínculo y bloquea el despliegue si el perfil requerido no está abierto.
- Políticas por ambiente: `MigrationEnvironmentPolicy` bloquea perfiles o sesiones en solo lectura; producción exige aprobación de sandbox para cada pendiente y la frase `PRODUCCION`, y un vínculo existente no se puede sustituir sin desvincularlo.
- Sandbox real por motor: `SandboxProviders` crea proyectos Docker Compose aislados para MySQL, MariaDB, PostgreSQL, SQL Server y Oracle, usa credenciales exclusivas de `labs/.env`, espera disponibilidad JDBC y elimina recursos al finalizar; MongoDB no acepta migraciones SQL.
- SQLite/H2: proveedores temporales locales; SQLite usa un archivo de prueba que se elimina al finalizar.
- Limpieza de fallos Docker: los recursos parciales se eliminan también si `compose up --wait` falla antes de abrir JDBC.
- Aprovisionamiento integrado: el IDE copia el Compose incluido y genera credenciales aleatorias en `%LOCALAPPDATA%\\AdisDB\\labs` (o en `ADISDB_LABS_DIR`) sin exigir editar `.env` a mano.
- Verificación de entrega corregida: `tools/verify-release-artifacts.ps1` comprueba el manifiesto STABLE versionado, el SHA-256 real del ZIP y `app/adisdb-version.txt` cuando no existe un manifiesto multiplataforma.
- Actualización desde manifiesto con hash SHA-256, centro de notificaciones, licencia visible y documentación de release.

## Parcial

- Database DevOps ya persiste el perfil por ambiente sin secretos; quedan pendientes políticas de permisos y confirmaciones más detalladas por ambiente.
- Catálogos nativos de varios motores tienen contratos y mocks, pero falta validación por versión, edición y permisos reales.
- MongoDB tiene exploración MQL; escritura controlada, `explain` y comparación documental avanzada siguen pendientes.
- CLI, MCP, CI/CD, Impact Analyzer, Time Machine, Performance Advisor, Health Center y SQL Testing Studio no están completos.

## Bloqueado por entorno externo

- Laboratorios reales MySQL/MariaDB, PostgreSQL, SQL Server y Oracle: requieren Docker/Testcontainers, controladores, versiones y credenciales aisladas.
- Batería integral con IA local, portapapeles y pruebas gráficas: requiere una sesión Windows interactiva.
- Firma pública del manifiesto: requiere certificado/autoridad de firma legítimos.

## Verificación de 0.19.118

- Compilación dirigida de todas las fuentes con JDK 17: OK. `build.ps1` no devolvió control en esta sesión por el bloqueo de archivos de OneDrive durante la limpieza de `build/classes`; el JAR y el paquete se regeneraron con las clases verificadas.
- `MigrationApprovalServiceTest`: OK contra H2 real en memoria; creación, lectura, validación y rechazo tras modificar el artefacto verificados.
- Paquete anterior comprobado antes de regenerar: `dist/AdisDB-0.19.113-win64.zip`.
- El código de perfiles persistentes y la revisión final compilaron con JDK 17.
- Paquete anterior: `dist/AdisDB-0.19.115-win64.zip`, 39.813.581 bytes, SHA-256 `8dc5741d02297d758a7021ecbaef205d55f42fad34c48f1b10b105fa6167505e`.
- El contrato `MigrationEnvironmentPolicyTest` se compiló y verificó con reglas de ambiente, destino cerrado y aprobaciones de producción.
- Paquete actual: `dist/AdisDB-0.19.116-win64.zip`, 39.512.339 bytes, SHA-256 `ec4a25786c63a1edc905c5dfc4b65f2b5f97d4749f48c6542b4b105112a66732`.
- `tools/verify-release-artifacts.ps1`: OK; el manifiesto, el hash, el marcador interno y la configuración del lanzador coinciden con 0.19.116.
- La comprobación de laboratorios 0.19.117 no encontró Docker en el entorno; MySQL/MariaDB, PostgreSQL, SQL Server y Oracle siguen `BLOCKED` sin evidencia inventada.
- `SandboxProvidersTest`: OK; selecciona los cinco proveedores Docker y el proveedor SQLite sin arrancar contenedores. La disponibilidad host sigue `BLOCKED` para Docker porque `docker` no está instalado.
- Paquete anterior: `dist/AdisDB-0.19.117-win64.zip`, 39.521.109 bytes, SHA-256 `24c71f74753522b8166a92143ef09aedb612d45c9f1742b08c178b051f6285e`.
- `tools/verify-release-artifacts.ps1`: OK; verificó manifiesto, SHA-256 y marcador interno de la entrega anterior antes de regenerar la nueva.
- `SandboxProvidersTest`: OK para MySQL, MariaDB, PostgreSQL, SQL Server, Oracle, SQLite y rechazo correcto de MongoDB; `MigrationEnvironmentPolicyTest`: OK.
- `MigrationSandboxServiceTest`: OK contra H2 real en memoria; aislamiento, `verify.sql`, limpieza compensatoria y cancelación verificados.
- Paquete actual: `dist/AdisDB-0.19.118-win64.zip`, 39.524.204 bytes, SHA-256 `1f384d2eddae92995e814b84dda6fb5dec8b00736de34231edc3fc48a5bae030`.
- `tools/verify-release-artifacts.ps1`: OK; el manifiesto, el hash, el marcador interno y la configuración del lanzador coinciden con 0.19.118.

## Próxima tarea exacta

Ejecutar los laboratorios Docker por motor, versión, edición y permisos. La política local no sustituye los privilegios efectivos del servidor.
