# Matriz de pruebas de AdisDB

Esta matriz separa el estado de implementación del nivel de evidencia. Una compilación correcta no se considera una prueba de motor real ni una verificación gráfica.

**Corte del 4 de diciembre de 2026.** Última matriz remota de 0.19.133, revisión `6b202d8`. Los resultados locales corresponden a esa revisión con los cambios del candidato. [Estado de implementación](../IMPLEMENTATION_STATUS.md)

| Escenario | Resultado | Evidencia | Alcance pendiente |
|---|---|---|---|
| Cinco combinaciones de escritorio | `PASSED` en CI | Windows x64, Linux x64 y ARM64, macOS Intel y Apple Silicon arrancaron el paquete y aprobaron regresiones de escritorio en 0.19.133. [Matriz remota](https://github.com/alexo8ec/IDE_Bases/actions/runs/47457489505) | Ejecutar la matriz sobre el candidato nuevo y ensayar instalación interactiva con cuenta restringida. |
| Explorador · mantenimiento individual | `PASSED` en H2 y `REAL_ENGINE_VERIFIED` en PostgreSQL 16.9 | Confirmación exacta, uso único, aislamiento de una tabla homónima y rechazo de la revisión previa a la reconexión. PostgreSQL devuelve 42501 a un rol sin permiso de escritura y conserva los datos. `DialogPositionTest` pasa en Windows. | Probar los comandos individuales en los demás motores y con más perfiles de permisos. |
| Mantenimiento · confirmación incierta | `PASSED` en H2 | Se ejecutó el commit en H2 y se simuló la pérdida de su respuesta. Otra conexión vio el cambio confirmado. El servicio informó un resultado incierto y mantuvo Auto-commit sin reactivar. | Simular el corte durante DDL y commit en motores nativos adicionales. |
| Línea base de catálogo y transferencia | `REAL_ENGINE_VERIFIED` en PostgreSQL 16.9 | `NativePostgresPerformanceProbe` verifica el contenido en cada una de 20 repeticiones de cada escenario y registra p50, p95 y heap muestreado. [Resultados](PERFORMANCE_BENCHMARKS.md) | Establecer regresiones entre builds y ampliar motores y tamaños. |
| Comparación · límite e informe | `PASSED` en H2 y Windows | `AdvancedDataCompareTest` prueba el mapeo, el recorrido de 25 005 filas, claves desfasadas, salida vacía de SQL cuando solo hay tablas parciales e inclusión de SQL de una tabla completa. El HTML conserva el estado y omite las claves y los datos de fila. `ComparisonWindowTest` comprueba la selección de objetos. | Repetir en motores nativos con distintos ordenamientos y probar informes programados. |
| Copia MySQL y MariaDB · columnas temporales | `REAL_ENGINE_VERIFIED` | `TableCopyStagingTest` en MySQL Community 8.4.13 con Connector/J 26.10.0 y MariaDB 12.3.3 con JDBC 4.0.0. Verifica `DATETIME(6)`, microsegundos, `TIMESTAMP(6) NULL`, ejecución de `ON UPDATE`, un `TIMESTAMP` con zona de sesión `+05:00` y una fecha cero con modo estricto en la sesión de trabajo. Usa dos esquemas desechables y prueba el acceso desde la misma conexión. | La definición de la tabla del usuario se mantuvo fuera del laboratorio. |
| Cuadrícula · revisión y sesión | `PASSED` en H2, `UI_VERIFIED` en Windows | `QueryEditIntegrationTest` verifica alcance, uso único, auditoría sin valores de fila, fallo de reversión y fallo al restablecer Auto-commit después de confirmar. `QueryGridIntegrationTest` cambia la transacción mientras está abierto el diálogo y comprueba que el borrador permanece y la fila no cambia. | Prueba gráfica en Linux y macOS y pruebas de transacción en más dialectos. |
| Cuadrícula · rol restringido y estado incierto | `REAL_ENGINE_VERIFIED` en PostgreSQL 16.9 y `PASSED` en prueba JDBC | JDBC 42.7.14 devuelve SQLSTATE 42501 al rol sin permiso de escritura y la fila conserva el valor original. `ManagedConnectionTest` comprueba que una sesión con un resultado incierto bloquea confirmaciones y nuevas ejecuciones, incluidas las sentencias que ya estaban abiertas. | Laboratorio con permisos diferenciados en los demás motores. |
| CLI · exclusión y pérdida de sesión en promoción | `REAL_ENGINE_VERIFIED` en PostgreSQL 16.9 | `NativePostgresRestoreTest` comprueba exclusión entre conexiones y termina el backend titular. La operación no puede seguir en otra sesión sin el bloqueo. Se usa staging aislado con TLS y JDBC 42.7.14. | Ensayar pérdida de sesión con MySQL, SQL Server y Oracle. |
| Aprobación del editor | `PASSED` en H2 y PostgreSQL 16.9 | `QuerySafetyTest` rechazó cambios de esquema, transacción y texto, y el reúso de la aprobación. `NativePostgresRestoreTest` cerró un backend aislado y confirmó el bloqueo de la aprobación anterior tras reconectar con JDBC 42.7.14. | Roles y dialectos adicionales. |
| Bytes revisados de una restauración | `PASSED` en H2, SQLite y MariaDB 12.3.3 | `PortableBackupServiceTest` editó el original durante la importación y el respaldo portátil en H2. `SqlTransferIntegrationTest` verificó la misma carrera en MariaDB nativa con JDBC 4.0.0. Ambos restauraron los valores revisados. Pasó además la restauración SQLite. | Caída y recuperación en Oracle Free. |
| Estado de la conexión durante un lote | `PASSED` | `ManagedConnectionTest` mantuvo bloqueada la sesión en un hilo y leyó desde otro el estado de conexión, Auto-commit, solo lectura, catálogo y esquema. | Medir latencia con carga real. |
| SQL programado y reportes | `PASSED` en H2 | `CsvJobsIntegrationTest` verificó aprobación, resultado y bloqueo al cambiar el perfil. El reporte rechazó `NEXT VALUE FOR` y la secuencia conservó su siguiente valor. | Otros dialectos y rutas de tareas. |
| Batería completa de cuadrícula y promoción CLI | `PASSED` | `test.ps1` y `tools/verify-desktop.py` terminaron con código 0 en Windows y Java 17. El laboratorio de PostgreSQL usó el mismo JAR que los cinco paquetes. Registro en `build/excellence-grid-promotion-tests.log`. | Oracle Free y verificaciones con permisos nativos en motores adicionales. |
| Batería completa del candidato de aprobación SQL | `PASSED` | `test.ps1` y las regresiones de `tools/verify-desktop.py` terminaron con código 0 en Windows y Java 17. Registro local en `build/excellence-write-guard-tests.log`. | Validaciones nativas y gráficas para otros entornos. |
| Batería completa del candidato anterior | `PASSED` | `test.ps1` terminó con código 0 en Windows y Java 17. Registro local en `build/excellence-0133-final-tests.log`. | Validaciones nativas y gráficas que requieren los entornos indicados en esta matriz. |
| Paquetes de cuadrícula y promoción CLI | `BUILD_VERIFIED` en cinco combinaciones | Windows x64, Linux x64 y ARM64, macOS Intel y Apple Silicon comparten el JAR comprobado. Verificados SHA-256, tamaños, scripts y arquitecturas. El ZIP Windows arrancó con su Java integrado. Registro en `build/excellence-grid-promotion-packages.log`. | Arranque nativo de este candidato en Linux y macOS. El manifiesto local BETA usa un dominio de pruebas. |
| Paquetes del candidato de aprobación SQL | `BUILD_VERIFIED` en cinco combinaciones | `tools/verify-platforms.py` comprobó hashes, tamaños, binarios y el mismo JAR. `tools/verify-desktop.py` arrancó el candidato Windows. Paquetes en `build/excellence-0133-write-guard/packages`. | Arranque del candidato en Linux y macOS. |
| Paquetes del candidato anterior | `BUILD_VERIFIED` en cinco combinaciones | `tools/verify-platforms.py` comprobó tamaños y hashes del manifiesto, arquitecturas, dependencias y coincidencia exacta del JAR. `tools/verify-desktop.py` arrancó el ZIP BETA de Windows con su runtime. | Arranque del candidato en Linux y macOS. |
| Actualizador Windows | `PASSED` local | El fallo provocado al relanzar restauró el ejecutable anterior y limpió la preparación en una ruta Unicode. `UpdateServiceTest`. | Ensayar instalación firmada y elevación restringida. |
| MySQL, MariaDB y SQL Server | `PASSED` en CI | Migración, verificación y compensación en Docker. SQL Server también restauró un respaldo lógico. [Matriz remota](https://github.com/alexo8ec/IDE_Bases/actions/runs/47457489505) | Roles, versiones y ediciones adicionales. |
| PostgreSQL Docker y descarga JDBC | `BLOCKED` en CI, `PASSED` en HTTPS de prueba | La descarga recibió HTTP 429 antes de abrir el motor. `SecureDownloadTest` reprodujo 429 seguido de 503, validó el tercer intento y comprobó que HTTP 404 y un `Retry-After` largo se informan sin reintentar. [Registro PostgreSQL](https://github.com/alexo8ec/IDE_Bases/actions/runs/47457489505/job/145476162262) | Repetir el laboratorio en Docker con el controlador fijado. |
| Oracle Free 23.5 | `FAILED` en CI, `CONTRACT_TESTED` local | JDBC dejó el esquema vacío en CI. `MigrationSandboxServiceTest` reprodujo ese contrato y comprobó el propietario activo, las mayúsculas y minúsculas de su nombre, el listado de respaldo, la exclusión de tablas ajenas y la invalidación de huellas. [Registro Oracle](https://github.com/alexo8ec/IDE_Bases/actions/runs/47457489505/job/145476162272) | Compensación y restauración nativas con la corrección. |
| Production Guardian de operaciones masivas | `PASSED` en H2 y SQLite | `DatabaseTableMaintenanceTest` confirma dependencias, preservación de vistas, alcance, destino exacto, rechazo de revisión reutilizada, cambio de plan, sesión distinta y transacción abierta. El archivo de auditoría se comprueba en una carpeta temporal. H2 también verifica el diagnóstico tras un cambio parcial, una reversión fallida y un fallo al restaurar el estado de una sesión tras confirmar la transacción. | Extender a otras escrituras y reproducir esos fallos y permisos en motores nativos adicionales. |
| Mantenimiento PostgreSQL y promoción TLS | `REAL_ENGINE_VERIFIED` | `NativePostgresRestoreTest` en PostgreSQL 16.9, controlador fijado 42.7.14 y perfil temporal. Se rechazó la revisión anterior a la reconexión, se preservaron vistas y se revirtió un DROP con dependencias. También se restauró el respaldo y se promovió una migración a staging desechable mediante TLS. | Roles de staging externo y controlador fijado en el trabajo Docker. |
| Diálogo de confirmación | `UI_VERIFIED` en Windows | `DialogPositionTest` comprobó el centrado, Cancelar como opción predeterminada y el botón habilitado solo con el nombre exacto del destino. | Prueba gráfica de la interacción en Linux y macOS. |
| Promoción de publicación | `BLOCKED` en CI | El trabajo que puede escribir en GitHub quedó omitido tras fallar la matriz. [Ejecución CI](https://github.com/alexo8ec/IDE_Bases/actions/runs/47457489505) | Ejecutar un ciclo completo con el candidato corregido y validar autenticidad de metadatos. |

El resto de la matriz conserva casos de los cortes anteriores. **Corte histórico reproducido** · 0.19.118 · 3 de diciembre de 2026 · commit `85aa027`.

## Estados

- **IMPLEMENTATION:** `IMPLEMENTED`, `PARTIAL`, `MISSING`, `UNSUPPORTED`.
- **VERIFICATION:** `UNIT_TESTED`, `CONTRACT_TESTED`, `INTEGRATION_TESTED`, `REAL_ENGINE_VERIFIED`, `UI_VERIFIED`, `NOT_VERIFIED`, `BLOCKED`.
- **SESSION_RESULT:** `PASSED`, `FAILED`, `BLOCKED`, `NOT_RUN`.

`UI_VERIFIED` solo se usa cuando existe una ejecución gráfica reproducible del escenario; una prueba Swing headless no alcanza ese nivel. `BUILD_VERIFIED` describe una compilación o verificador de artefactos, no una prueba de motor.

## Evidencia reproducida en esta sesión

| Escenario | Implementación | Evidencia | Resultado de sesión | Motor / versión / driver / rol | Commit · comando · fecha | Evidencia redactada | Limitación |
|---|---|---|---|---|---|---|---|
| Compilación y paquete | IMPLEMENTED | BUILD_VERIFIED | PASSED | Java 17.0.20; sin motor | `85aa027` · `build.ps1` · 2026-12-03 | `Compilacion lista`; `verify-release-artifacts.ps1` verificó 0.19.118 | No incluye firma pública ni laboratorio Docker |
| Sandbox H2 en memoria | IMPLEMENTED | INTEGRATION_TESTED | PASSED | H2 local 2.x (`build/h2-test.jar`); rol de prueba | `85aa027` · `MigrationSandboxServiceTest` · 2026-12-03 | aislamiento, `verify.sql`, limpieza compensatoria y cancelación OK | H2 no acredita compatibilidad de otro motor |
| Sandbox SQLite temporal | IMPLEMENTED | INTEGRATION_TESTED | PASSED | SQLite JDBC local; archivo temporal; rol de prueba | `85aa027` + cambios locales · `SandboxProvidersTest`, `SQLiteConnectionTest`, `SQLiteMetadataReaderTest` · 2026-12-03 | archivo creado antes de abrirlo, SELECT, solo lectura, rollback y `table_xinfo` OK | WAL, FTS y bases adjuntas no cubiertos |
| Proveedores Docker Compose | IMPLEMENTED | CONTRACT_TESTED | BLOCKED | MySQL/MariaDB/PostgreSQL/SQL Server/Oracle; Docker CLI/daemon ausente | `85aa027` · `SandboxProvidersTest`; `Get-Command docker` · 2026-12-03 | selección de proveedores y aprovisionamiento de Compose/env OK; Docker no disponible | Falta servidor aislado, versión, edición, driver y permisos efectivos |
| Aprobación ligada al artefacto | IMPLEMENTED | INTEGRATION_TESTED | PASSED | H2 local; rol de prueba | `85aa027` · `MigrationApprovalServiceTest` · 2026-12-03 | hash, lectura, validación e invalidación tras cambiar artefacto OK | Falta revalidación contra cada motor real |
| Políticas por ambiente y destino | IMPLEMENTED | INTEGRATION_TESTED | PASSED | Fixture JDBC; rol de prueba | `85aa027` · `MigrationEnvironmentPolicyTest` · 2026-12-03 | solo lectura, producción, destino cerrado y aprobación incompleta bloqueados | Privilegios reales del servidor pendientes |
| Copia con staging | IMPLEMENTED | INTEGRATION_TESTED | PASSED | H2 local; rol de prueba | `85aa027` · `TableCopyStagingTest`, `TransferCompatibilityPolicyTest` · 2026-12-03 | reemplazo protegido, preservación y políticas STRICT/COMPATIBLE/BEST_EFFORT OK | Faltan pruebas reales multimotor |
| Comparación DevOps y tres vías | IMPLEMENTED | INTEGRATION_TESTED | PASSED | Fixture JDBC; sin servidor real | `85aa027` · `DatabaseDevOpsPanelTest`, `ThreeWaySchemaDiffTest`, `ThreeWayReviewPanelTest` · 2026-12-03 | selector visible tras comparación asíncrona; panel tres vías redimensionable y fuentes accesibles | UI completa y HiDPI requieren sesión gráfica |
| Cliente IA | PARTIAL | CONTRACT_TESTED | BLOCKED | HTTP local de prueba; rol de prueba | `85aa027` · `AiClientTest` · 2026-12-03 | PASSED con permiso de loopback; ejecución estándar quedó bloqueada por `Permission denied: connect` del entorno | No se contactó Vicky ni servicios externos; token y Tailscale no se verificaron |
| Laboratorios reales | PARTIAL | REAL_ENGINE_VERIFIED | BLOCKED | Todos los motores Docker | `85aa027` · sin Docker disponible · 2026-12-03 | No se ejecutó ningún servidor real ni se usaron credenciales | Requiere Docker/Podman, imágenes fijadas, drivers y credenciales temporales |

## Quality gate P0.1

| Área | Implementación | Verificación | Evidencia | Limitación actual |
|---|---|---|---|---|
| Compilación Java 17 | IMPLEMENTED | UNIT_TESTED | `build.ps1` completó la compilación del JAR 0.19.106 | No sustituye pruebas de ejecución |
| Políticas de transferencia y defaults por columna | IMPLEMENTED | UNIT_TESTED | `TransferCompatibilityPolicyTest`, `TableCopyDialectTest`, batería integral `test.ps1` | Falta prueba real de cada versión de motor |
| Reemplazo protegido mediante staging | IMPLEMENTED | INTEGRATION_TESTED | `TableCopyStagingTest` con H2 y batería integral `test.ps1` | Falta laboratorio real por motor; SQL Server y motores no soportados rechazan el reemplazo de forma segura |
| Catálogo normalizado e inmutabilidad | IMPLEMENTED | UNIT_TESTED | `MetadataCatalogTest` | Fixture JDBC, no servidor real |
| Caché e invalidación | IMPLEMENTED | UNIT_TESTED | `MetadataCatalogCacheTest` | Caché en memoria por sesión |
| Cancelación de catálogo | IMPLEMENTED | UNIT_TESTED | `MetadataCatalogCancellationTest` | No mide cancelación de red por motor |
| Dependencias set-based | IMPLEMENTED | CONTRACT_TESTED | `MetadataDependencyReaderTest` | Permisos y versiones reales pendientes |
| Frontera de adaptadores y listados nativos | PARTIAL | CONTRACT_TESTED | `DatabaseAdapterTest`, `SchemaCatalogAdapterTest`, `MysqlNativeCatalogTest`, `PartitionCatalogAdapterTest`, `PostgresRoutineAdapterTest`, `OracleRoutineAdapterTest`, `MongoNativeClientTest` y `MongoCatalogSupportTest` | Faltan laboratorios reales por versión, edición y permisos |
| Particiones nativas | PARTIAL | CONTRACT_TESTED | `PartitionCatalogAdapterTest`; SQL por `INFORMATION_SCHEMA.PARTITIONS`, `pg_inherits` y `ALL_TAB_PARTITIONS` | No se afirma soporte para subparticiones ni se sustituye la prueba contra servidores reales |
| Catálogo FULL sobre más de 200 tablas | IMPLEMENTED | UNIT_TESTED | `MetadataCatalogFullModeTest` | El recorrido JDBC completo aún debe medirse por motor |
| Objetos nativos en snapshots | PARTIAL | CONTRACT_TESTED | `MetadataCatalogNativeObjectsTest` verifica más de un esquema visible en PostgreSQL; MySQL/MariaDB ya recorren rutinas, triggers y eventos por `information_schema` | Todos los motores requieren laboratorios reales y permisos diferenciados |
| Cobertura y estado de objetos | IMPLEMENTED | UNIT_TESTED | `MetadataCatalogCoverageTest` | Integrar estados en UI/CLI/MCP y validar permisos reales |
| Capacidades observadas frente a teóricas | IMPLEMENTED | UNIT_TESTED | `MetadataCatalogTest` | Falta poblar rutinas y triggers en catálogos nativos completos |
| Comparación Database DevOps | PARTIAL | INTEGRATION_TESTED | `DatabaseDevOpsPanelTest`, `ThreeWaySchemaDiffTest` y `MigrationSandboxServiceTest` | Confirmación visual y ejecución controlada por ambiente siguen pendientes; el sandbox se verifica con H2 real |
| Sandbox de migraciones | PARTIAL | INTEGRATION_TESTED | `MigrationSandboxServiceTest` ejecuta H2 en memoria, `up/verify/down`, huella estructural, cancelación y rechazo de destinos no aislados | Faltan laboratorios reales de MySQL/MariaDB, PostgreSQL, SQL Server y Oracle |
| Resultados SQL y edición | IMPLEMENTED | INTEGRATION_TESTED | `QueryGridIntegrationTest`, `QuerySafetyTest` | Pruebas reales por permisos pendientes |
| Pestañas y contexto de catálogo | IMPLEMENTED | INTEGRATION_TESTED | `QueryTabsTest`, `QuerySafetyTest` | UI completa requiere sesión gráfica |
| Iconos, temas y contraste | IMPLEMENTED | UI_VERIFIED | `AppearanceTest`, `ButtonContrastTest` | Debe repetirse con matriz HiDPI |
| Diagrama ER | PARTIAL | UNIT_TESTED | `DiagramLayoutTest`, `DiagramCardSizingTest` | Falta benchmark visual 500/1.000/5.000 |
| SQLite | PARTIAL | CONTRACT_TESTED | `SQLiteConnectionTest`, `SQLiteMetadataReaderTest` crea un trigger en el archivo temporal y lo recupera desde `sqlite_master`, `SqliteNativeCatalogTest` y pruebas de objetos | WAL, FTS, bases adjuntas y restauración real pendientes |
| MySQL/MariaDB | PARTIAL | CONTRACT_TESTED | `MysqlTableDesignTest`, contratos de metadatos | Laboratorio real por versión pendiente |
| PostgreSQL | PARTIAL | CONTRACT_TESTED | `PostgresSupportTest`, `PostgresRoutineAdapterTest` | RLS, publicaciones y permisos reales pendientes |
| Oracle | PARTIAL | CONTRACT_TESTED | `OracleRoutineAdapterTest` | CDB/PDB, DBMS_XPLAN y permisos reales pendientes |
| SQL Server | PARTIAL | CONTRACT_TESTED | `EngineAdministrationTest`, pruebas de catálogo | Query Store, Agent y ediciones reales pendientes |
| MongoDB | PARTIAL | UNIT_TESTED | `MongoCatalogSupportTest`, `MongoNativeClientTest` | CRUD, Explain, edición documental y servidor real pendientes |
| Cliente IA | PARTIAL | CONTRACT_TESTED | `AiClientTest` pasó con un servidor HTTP local; la conectividad externa de Vicky respondió `401 No autorizado` sin credenciales | La prueba local no valida el modelo real de Vicky; para usarlo se necesita el token privado y Tailscale activo |

## Canales de entrega

| Canal | Criterio | Estado |
|---|---|---|
| NIGHTLY | Suite amplia, benchmarks y pruebas de laboratorio disponibles; manifiesto aislado por canal | CONTRATO EN WORKFLOW |
| BETA | Quality gate P0, pruebas de integración, paquete reproducible y manifiesto aislado por canal | CONTRATO EN WORKFLOW |
| STABLE | Ninguna prueba crítica fallida o saltada, artefactos y hashes verificados en `dist` | PARCIAL |

La selección de canal está implementada en `.github/workflows/publish.yml` mediante `workflow_dispatch.channel` y se valida en el manifiesto (`channel`). `STABLE` conserva las rutas históricas; `BETA` y `NIGHTLY` se publican bajo `dist/channels/beta` y `dist/channels/nightly`. Esto no equivale todavía a una matriz de pruebas reales por canal ni a una publicación remota: el workflow debe ejecutarse y sus artefactos deben revisarse antes de promocionar una entrega.

Una ejecución bloqueada se conserva como `BLOCKED`; no se convierte en aprobada por omisión.
