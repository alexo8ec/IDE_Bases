# Auditoría de AdisDB 0.19.118

**Fecha:** 3 de diciembre de 2026  
**Commit base evaluado:** `85aa027` · cambios de esta auditoría permanecen locales y sin push  
**Versión efectiva:** `VERSION`, lanzador, JAR y manifiesto reportan `0.19.118`.

## Alcance y seguridad

Se revisaron las hojas de ruta, el estado de implementación, las matrices de pruebas/paridad, el flujo de sandbox y los scripts de build/verificación. No se hizo push, no se publicó una release y no se ejecutaron operaciones contra conexiones reales. Las credenciales, rutas sensibles y datos de prueba se excluyeron de este informe.

## Resultado ejecutivo

- **Funciona y tiene evidencia:** compilación Java 17, paquete verificable, sandbox H2 y SQLite temporal, aprobaciones ligadas a hashes, políticas por ambiente, staging de transferencia y comparación/tres vías con el panel redimensionable.
- **Funciona como contrato, pero no está certificado por motor:** proveedores Docker para MySQL, MariaDB, PostgreSQL, SQL Server y Oracle; sus Compose y credenciales locales se preparan automáticamente, pero este equipo no tiene Docker CLI/daemon.
- **Bloqueado por entorno:** laboratorios reales multimotor, verificación gráfica HiDPI y la prueba IA estándar que abre loopback. `AiClientTest` pasó al repetirla con permiso local; no se contactaron proveedores externos.
- **Correcciones implementadas en esta sesión:** el panel “Tres vías” ahora usa un separador vertical arrastrable entre la lista de objetos y las tres fuentes, conserva alturas mínimas y muestra una ayuda visible; además, el proveedor SQLite crea el archivo temporal antes de abrir JDBC, evitando el error “No se encontró un archivo SQLite legible”. Se añadieron regresiones para ambos casos.

## Comandos y resultados

| Comando / ruta | Resultado |
|---|---|
| `build.ps1` | PASSED · JAR generado en `build/nexodb-studio.jar` |
| `build.ps1 -BuildRoot <carpeta temporal>` | PASSED · JAR aislado generado fuera de OneDrive |
| `ThreeWayReviewPanelTest` | PASSED · separador y áreas de revisión no colapsan |
| `SandboxProvidersTest` | PASSED · selección de proveedores, aprovisionamiento local y ciclo de vida SQLite |
| `MigrationSandboxServiceTest` | PASSED · H2, verify, limpieza y cancelación |
| `MigrationApprovalServiceTest` | PASSED · hash e invalidación |
| `MigrationEnvironmentPolicyTest` | PASSED · compuertas de ambiente |
| `TableCopyStagingTest` / `TransferCompatibilityPolicyTest` | PASSED |
| `DatabaseDevOpsPanelTest` / `ThreeWaySchemaDiffTest` | PASSED |
| `SQLiteConnectionTest` / `SQLiteMetadataReaderTest` | PASSED |
| `AiClientTest` | BLOCKED en runner restringido; PASSED con loopback permitido |
| `package.ps1` | PASSED · aplicación portable y ZIP de prueba regenerados |
| `tools/verify-release-artifacts.ps1` | PASSED · paquete 0.19.118, marcador, JAR y SHA verificados |
| `tools/package-platforms.py --offline` | PASSED · DEB Linux x64/arm64 y ZIP macOS x64/arm64 generados con runtimes Temurin nativos |
| `tools/verify-platforms.py` | PASSED en validación estructural · SHA-256, arquitectura, permisos, lanzadores, JAR, metadatos y licencias verificados; `bash -n` queda pendiente porque Git Bash está restringido en este runner |

La batería `test.ps1` se detuvo al llegar a `AiClientTest` por una denegación del entorno al abrir un servidor HTTP local; las pruebas anteriores de la batería pasaron. No se presenta esa ejecución parcial como suite completa.

El JAR y el paquete de prueba local contienen las correcciones de esta sesión. El ZIP regenerado mide 39.356.028 bytes y tiene SHA-256 `221faa80e08b78d8575c9da593153d59b0ed580d056cd37dc6570be6f827ed00`. Aunque el manifiesto se verificó, no se hizo push ni publicación remota.

La entrega multiplataforma de esta sesión contiene cuatro artefactos versionados: Linux `.deb` para x64 y arm64, y aplicaciones macOS `.zip` para Intel y Apple Silicon. Cada uno incorpora un runtime Temurin 17 del CPU objetivo y el mismo JAR verificado. Se validaron los contenedores, hashes, arquitectura, permisos, lanzadores, metadatos y licencias sin ejecutar binarios Linux/macOS en este equipo Windows; por tanto, todavía falta el smoke test de instalación y arranque en cada sistema, además de firma/notarización de release.

## Sobre Docker dentro del IDE

AdisDB ya incluye los Compose, puertos aislados, credenciales aleatorias y limpieza del laboratorio. No incluye un daemon Docker embebido: en Windows ese motor requiere Docker Desktop o un runtime compatible (Podman/WSL2), virtualización y permisos del sistema. Incluirlo dentro del IDE no resolvería esas dependencias y añadiría un componente privilegiado difícil de actualizar y auditar. Por eso el producto mantiene H2/SQLite autocontenidos y muestra un bloqueo explícito para los cinco laboratorios Docker hasta que exista un runtime disponible.

## Qué falta

1. Ejecutar los laboratorios Docker por motor, versión, edición y tres roles de permisos; registrar identidad, driver, catálogo, aplicación, aserciones, cancelación, limpieza y revalidación del destino.
2. Completar firma verificable, protección contra downgrade y pruebas de actualización por canal.
3. Convertir CLI/MCP e IA en superficies gobernadas sobre los servicios compartidos, con consentimiento, destino explícito, aprobación y auditoría.
4. Medir memoria, primer resultado, exportación por streaming y diagramas de 500/1.000/5.000 objetos en una sesión gráfica real.

La matriz detallada y sus limitaciones quedan en [TEST_MATRIX.md](TEST_MATRIX.md) y [PROFESSIONAL_PARITY_MATRIX.md](PROFESSIONAL_PARITY_MATRIX.md). El estado operativo general sigue en [IMPLEMENTATION_STATUS.md](../IMPLEMENTATION_STATUS.md).
