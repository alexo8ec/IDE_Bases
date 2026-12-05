# Matriz de pruebas de AdisDB

Esta matriz separa el estado de implementación del nivel de evidencia. Una compilación correcta no se considera una prueba de motor real ni una verificación gráfica.

**Corte local · 0.19.133 BETA · 4 de diciembre de 2026.** La regresión de respaldo con esquemas JDBC de nombres similares falló con el binario publicado 0.19.132 y pasó con 0.19.133. Se verificaron el respaldo de un solo esquema y la restauración de Unicode, datos binarios VARBINARY en H2, clave primaria y valor predeterminado. La prueba real de Oracle quedó `BLOCKED` al detectar que Docker en modo Linux no está disponible.

**Último corte remoto · 0.19.132 · 4 de diciembre de 2026.** [Registro completo](../IMPLEMENTATION_STATUS.md)

| Escenario | Resultado | Evidencia | Alcance pendiente |
|---|---|---|---|
| Paquetes Windows x64, Linux x64 y macOS ARM64 | `PASSED` | Arrancaron Java integrado y CLI 0.19.132. Pasaron regresiones JDBC y del actualizador en la [matriz f785713](https://github.com/alexo8ec/IDE_Bases/actions/runs/47424698752). | Instalación interactiva y UAC con cuenta restringida, Linux ARM64 y macOS Intel. |
| Actualizador Windows local | `PASSED` | ZIP 0.19.130 → candidato 0.19.132 en instalación temporal. El fallo provocado al relanzar restauró el ejecutable de origen en una ruta Unicode y limpió el directorio de preparación. | Ensayar instalación firmada y actualización restringida. |
| MySQL, MariaDB, PostgreSQL y SQL Server | `PASSED` | Ensayo nativo Docker con comprobación SQL y compensación. SQL Server también restauró el respaldo lógico. [Registros de CI](https://github.com/alexo8ec/IDE_Bases/actions/runs/47424698752) | Matriz de roles, versiones y ediciones. |
| Oracle 23.5 | `FAILED` en CI, contrato del ajuste local `PASSED` | El orden de lectura de LONG dejó de fallar en el punto anterior. Una tabla interna visible impidió calcular las huellas. El caso local verifica el filtro por propietario, cambio de default y fallo por columnas inaccesibles del esquema propio. [Registro Oracle](https://github.com/alexo8ec/IDE_Bases/actions/runs/47424698752/job/145362039276) | Repetir fase nativa con el ajuste y llegar a respaldo/restauración de Unicode y RAW. |
| Publicación manual y cadena de pruebas | `PASSED` local | YAML y PowerShell válidos. Solo el trabajo posterior a la matriz tiene permiso de escritura. Se rechazó un candidato incompleto y otro de versión distinta. | Primera ejecución remota del flujo modificado y firma de metadatos. |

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
