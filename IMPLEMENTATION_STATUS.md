# AdisDB — estado de implementación

**Versión actual de escritorio:** 0.19.121
**Fecha:** 3 de diciembre de 2026
**Entrega de referencia:** 0.19.120 publicada en el canal de `main`. La entrega 0.19.121 está preparada localmente.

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
- Corrección de sandbox SQLite: el proveedor crea el archivo temporal antes de abrir JDBC; evita el error de archivo SQLite inexistente al validar migraciones desde una conexión SQLite.
- Build reproducible: `build.ps1` acepta `-BuildRoot` o `ADISDB_BUILD_DIR` para compilar fuera de carpetas sincronizadas; la ruta `build` se mantiene por defecto y se verificó una salida aislada.
- Revisión de tres vías: la lista de objetos y las tres fuentes usan un divisor vertical arrastrable, alturas mínimas y una ayuda visible; `ThreeWayReviewPanelTest` evita que el contenido se monte o desaparezca.
- Verificación de entrega corregida: `tools/verify-release-artifacts.ps1` comprueba el manifiesto STABLE versionado, el SHA-256 real del ZIP y `app/adisdb-version.txt` cuando no existe un manifiesto multiplataforma.
- Actualización desde manifiesto con hash SHA-256, centro de notificaciones, licencia visible y documentación de release.
- Distribución multiplataforma 0.19.118: DEB Linux x64/arm64 y ZIP macOS x64/arm64 generados offline con runtimes Temurin 17 nativos, hashes `.sha256` y catálogo `dist/platform-packages.json`.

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
- `tools/verify-platforms.py`: validación estructural OK para los cuatro paquetes Linux/macOS (SHA-256, arquitectura, permisos, lanzadores, JAR, metadatos y licencias). El chequeo automático de `bash -n` no puede ejecutarse en este runner Windows por una restricción de Git Bash y queda como comprobación pendiente en Linux/macOS.
- `SandboxProvidersTest`: OK; selecciona los cinco proveedores Docker y el proveedor SQLite sin arrancar contenedores. La disponibilidad host sigue `BLOCKED` para Docker porque `docker` no está instalado.
- Paquete anterior: `dist/AdisDB-0.19.117-win64.zip`, 39.521.109 bytes, SHA-256 `24c71f74753522b8166a92143ef09aedb612d45c9f1742b08c178b051f6285e`.
- `tools/verify-release-artifacts.ps1`: OK; verificó manifiesto, SHA-256 y marcador interno de la entrega anterior antes de regenerar la nueva.
- `SandboxProvidersTest`: OK para MySQL, MariaDB, PostgreSQL, SQL Server, Oracle, SQLite y rechazo correcto de MongoDB; `MigrationEnvironmentPolicyTest`: OK.
- `MigrationSandboxServiceTest`: OK contra H2 real en memoria; aislamiento, `verify.sql`, limpieza compensatoria y cancelación verificados.
- Paquete de prueba regenerado: `dist/AdisDB-0.19.118-win64.zip`, 39.356.028 bytes, SHA-256 `221faa80e08b78d8575c9da593153d59b0ed580d056cd37dc6570be6f827ed00`.
- `tools/verify-release-artifacts.ps1`: OK; el manifiesto, el hash, el marcador interno y la configuración del lanzador coinciden con 0.19.118.
- Auditoría local del 3 de diciembre de 2026: `build.ps1`, `SandboxProvidersTest`, `MigrationSandboxServiceTest`, `MigrationApprovalServiceTest`, `MigrationEnvironmentPolicyTest`, `TableCopyStagingTest`, `DatabaseDevOpsPanelTest`, `ThreeWayReviewPanelTest` y las pruebas SQLite: OK. El runner integral se detuvo en `AiClientTest` por la restricción de loopback del entorno; la prueba pasó al repetirla con permiso local. Ver `docs/AUDIT-0.19.118-2026-12-03.md`.
- Paquetes multiplataforma generados: `dist/AdisDB-0.19.118-linux-x64.deb`, `dist/AdisDB-0.19.118-linux-arm64.deb`, `dist/AdisDB-0.19.118-macos-x64.zip` y `dist/AdisDB-0.19.118-macos-arm64.zip`; sus hashes y runtimes quedan registrados en `dist/platform-packages.json`.

## Entrega de escritorio 0.19.119

- Compilados el instalador y el ZIP de actualización para Windows x64, los DEB de Linux x64 y ARM64 y los ZIP de macOS Intel y Apple Silicon.
- `dist/update-manifest.json` ofrece un paquete por plataforma y conserva los campos de compatibilidad para Windows. `dist/release-manifest.json` y `dist/SHA256SUMS.txt` inventarían y verifican los archivos de entrega.
- El actualizador seleccionó y verificó localmente los cinco paquetes. Las pruebas de consulta entre bases, paginación, seguridad de consultas, historial y actualización pasaron. La verificación cruzada comprobó los archivos y lanzadores desde Windows. Falta probar instalación y arranque en Linux y macOS.
- Entrega generada localmente. El canal HTTPS requiere publicar el manifiesto y los paquetes en las rutas indicadas para que AdisDB los ofrezca.

## Entrega de escritorio 0.19.120

- Los clientes nuevos reconocen el enlace oficial histórico de GitHub Releases y el enlace actual de `main`. El flujo de publicación estable ofrece el mismo manifiesto en ambos enlaces y conserva la entrada de Windows que leen los clientes antiguos.
- El mismo SELECT sobre tablas de 58, 57 y 58 columnas pasó con Connector/J y un servidor MariaDB temporal, usando USE entre bases. Las pruebas de diagnóstico también pasaron con finales de línea de Windows.
- Verificación remota del 3 de diciembre: el manifiesto de `main` sirve 0.19.120 para las cinco plataformas. El enlace histórico de GitHub Releases sigue sirviendo 0.10.4. Falta sincronizarlo con **Publicar AdisDB**, `STABLE` y `prebuilt`.

## Mejora local posterior a 0.19.120

- El sandbox compensa una aplicación parcial y bloquea la aprobación si, después de `down.sql`, cambia la estructura de tablas, vistas o columnas según JDBC.
- SQLite consume cada resultado JDBC una vez y completa la verificación de la migración. Si el proveedor falla al cerrar, la ejecución no devuelve una aprobación válida.
- Evidencia nativa en MariaDB 10.4.32 con JDBC 4.0.0. Quedan por probar los proveedores Docker, sus versiones fijadas y los perfiles restringidos en esos contenedores.

### Ampliación de pruebas

- H2 y MariaDB comprobaron cancelación durante `up.sql`, compensación del primer DDL y cierre de conexión y recursos.
- En MariaDB 10.4.32 se verificaron permisos efectivos con cuentas de lectura, datos y estructura. La matriz de Docker para motores y versiones fijados sigue pendiente.
- La prueba del artefacto exige que `verify.sql` compruebe la tabla en el esquema de PostgreSQL. Esta prueba se incorporó a los comandos de pruebas de Windows y Unix.
- La batería dirigida pasó 22 de 22 pruebas de migración, catálogo, consultas y actualización. La integración nativa adicional de MariaDB también pasó. El compilado de prueba y las verificaciones se generaron en `build/qa-migration-permissions`.

## Entrega local de escritorio 0.19.121

- Desde un perfil guardado, AdisDB recupera las credenciales en segundo plano y solicita únicamente la que falta o no pudo abrirse. Conserva la otra credencial y guarda la nueva después de una conexión exitosa.
- La prueba de actualización abrió una instancia temporal de MariaDB con los controladores MySQL y MariaDB. La 0.19.121 reutilizó la credencial de prueba protegida por Windows que guardó la 0.19.120.
- El instalador y el ZIP de Windows, los DEB de Linux y los ZIP de macOS quedaron verificados. Los cinco paquetes de actualización incluyen sus dependencias JDBC y SSH y coinciden con los SHA-256 del manifiesto. La instalación y conexión nativas en Linux y macOS siguen pendientes de prueba.
- Para distribuirla desde la aplicación, publica la entrega y el manifiesto estable juntos.

## Próxima tarea exacta

Ejecutar los laboratorios Docker por motor, versión, edición y permisos. Después, verificar instalación y actualización en Linux y macOS, completar la firma de distribución y ampliar la paridad de transferencias y automatización. Las prioridades se detallan en `ADISDB_MASTER_ROADMAP.md`.
