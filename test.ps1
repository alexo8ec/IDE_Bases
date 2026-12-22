$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$javacCommand = Get-Command javac -ErrorAction Stop
$jdkBin = Split-Path -Parent $javacCommand.Source
$env:PATH = "$jdkBin;$env:PATH"
& (Join-Path $projectRoot 'build.ps1')
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
$testRoot = Join-Path $projectRoot 'build\test-classes'
$mainClasspath = "$projectRoot\build\classes;$projectRoot\build\lib\flatlaf-3.7.2.jar;$projectRoot\build\lib\flatlaf-extras-3.7.2.jar;$projectRoot\build\lib\jsvg-2.1.0.jar;$projectRoot\build\lib\jsch-2.28.0.jar"
if (Test-Path $testRoot) { Remove-Item -LiteralPath $testRoot -Recurse -Force }
New-Item -ItemType Directory -Path $testRoot -Force | Out-Null
$tests = Get-ChildItem -LiteralPath (Join-Path $projectRoot 'tests') -Filter '*.java' -Recurse | ForEach-Object { $_.FullName }
$issuerSupport = @((Join-Path $projectRoot 'license-issuer/src/com/nexodb/issuer/IssuerAuthority.java'), (Join-Path $projectRoot 'license-issuer/src/com/nexodb/issuer/IssuerVault.java'))
$testArguments = Join-Path $testRoot 'javac-tests.args'
$quotedTests = (@($tests) + $issuerSupport) | ForEach-Object { '"' + $_.Replace('\', '/') + '"' }
[System.IO.File]::WriteAllLines($testArguments, [string[]]$quotedTests, [System.Text.UTF8Encoding]::new($false))
& javac '-J-Dfile.encoding=UTF-8' -encoding UTF-8 -cp $mainClasspath -d $testRoot "@$testArguments"
if ($LASTEXITCODE -ne 0) { throw 'La compilacion de pruebas fallo.' }
$testClasspath = "$testRoot;$mainClasspath"
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.PlanDiagnosticsTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del diagnostico de planes fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.IndexAdvisorTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de sugerencias de indices por motor fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.util.SqlTextTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.util.SqlFormatterTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del formateador SQL fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.SqlOccurrenceEditingTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de selección y edición múltiple fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.CoreTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del nucleo fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.JdbcSessionTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de credenciales JDBC fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.ExplorerOperationsTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de operaciones del explorador fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.tools.GitProjectAutomationTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de automatización Git fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.QueryTimingTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de medicion por fases de consultas fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.SshTunnelTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de tuneles SSH fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.debug.MysqlProcedureTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de instrumentacion de procedimientos fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.StoredObjectServiceTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de reemplazo de vistas por motor fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.util.StoredObjectFormatStoreTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de formato persistente de objetos fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.JdbcMultipleResultsTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de multiples resultados JDBC fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ai.AiClientTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del cliente IA fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.AiProposalReviewTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de la revisión local de SQL propuesto fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.reporting.ReportingTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del motor de reportes fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.reporting.ReportDesignerTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del disenador de reportes fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.ManagedConnectionTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de mantenimiento de conexiones fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.util.BackgroundOperationsTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del control de operaciones en segundo plano fallaron.' }
& java '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.util.AuditLogTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de auditoria local segura fallaron.' }
& java '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.util.WorkspaceRecoveryStoreTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de recuperacion del espacio de trabajo fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.PerformanceDiagnosisTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del diagnostico automatico fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.ServerActivityTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del monitor de sesiones fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.ServerHealthTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de deadlocks y replicacion fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.EngineAdministrationTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de administracion especifica por motor fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.DatabaseAdapterTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba de la fachada de adaptadores falló.' }
& java '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.util.ServerMonitorHistoryTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del historial seguro del monitor fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.SchemaObjectListerTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de tablas del explorador fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.HelpManualPanelTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del manual integrado fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.BackgroundOperationsPanelTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del panel de operaciones en segundo plano fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.UserAdministrationTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de usuarios por motor fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.ForeignKeyLookupTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de registros relacionados fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.ui.AccountConnectionUiTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de formularios y contrasenas fallaron.' }
if (Test-Path -LiteralPath (Join-Path $projectRoot 'build/sqlite-test.jar')) {
    & java '-Dnexodb.disableDraftPersistence=true' -cp "$testClasspath;$projectRoot/build/lib/*" com.nexodb.db.SQLiteConnectionTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de conexion SQLite fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' -cp "$testClasspath;$projectRoot/build/lib/*" com.nexodb.db.SQLiteMetadataReaderTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de metadatos nativos SQLite fallaron.' }
    & java '-Dflatlaf.uiScale=2' -cp "$testClasspath;$projectRoot/build/lib/*" com.nexodb.ui.FirstStepsTest --window
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de primeros pasos, importación y ensayo reproducible fallaron.' }
}
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.MysqlTableDesignTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del diseno de tablas fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.PostgresSupportTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de seleccion de bases PostgreSQL fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.PostgresRoutineAdapterTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba del adaptador de rutinas PostgreSQL falló.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.OracleRoutineAdapterTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba del adaptador de rutinas Oracle falló.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.MysqlNativeCatalogTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba del catálogo nativo MySQL/MariaDB falló.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.SqliteNativeCatalogTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba del catálogo nativo SQLite falló.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.SchemaCatalogAdapterTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba del catálogo de esquemas falló.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.PartitionCatalogAdapterTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba del catálogo de particiones falló.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.ui.CompletionInteractionTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba de autocompletado fallo.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.ResultCellEditorDialogTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba de editores de resultados fallo.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.ZeroDateTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba de fechas cero fallo.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.util.SecretStoreTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba del almacen seguro de contrasenas fallo.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.util.DataExporterTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba de exportacion de datos fallo.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.DriverDownloadServiceTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba del gestor de adaptadores JDBC fallo.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.update.UpdateServiceTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del actualizador fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.update.VersionHistoryTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba del historial de versiones fallo.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.update.PackagedVersionTest (Join-Path $projectRoot 'build\nexodb-studio.jar')
if ($LASTEXITCODE -ne 0) { throw 'La versión incorporada en el paquete no coincide con VERSION.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.AppearanceTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de apariencia fallaron.' }
foreach ($zoom in @('default', '80', '85', '90', '125', 'invalid')) {
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.AppearanceZoomTest $zoom
    if ($LASTEXITCODE -ne 0) { throw "Falló la prueba de zoom para $zoom." }
}
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.NotificationBadgeButtonTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba de la insignia de notificaciones fallo.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.SqlLineNumbersTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de numeros de linea fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.util.SecureDownloadTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de descarga HTTPS fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.LanguageSwitchTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de cambio de idioma en vivo fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.ui.LanguageWindowTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba de idioma en la ventana real fallo.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.ui.DialogPositionTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba de centrado de dialogos fallo.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.SchemaMetadataReaderTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de lectura de esquemas fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.MetadataCatalogTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del catálogo normalizado fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.MetadataCatalogFullModeTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba del modo FULL del catálogo falló.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.MetadataCatalogCancellationTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba de cancelación del catálogo falló.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.MetadataCatalogNativeObjectsTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba de objetos nativos del catálogo falló.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.MetadataCatalogCoverageTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba de cobertura explícita del catálogo falló.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.tools.ThreeWaySchemaDiffTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de comparación de tres vías fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.ThreeWayReviewPanelTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba de revisión de tres vías falló.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.DatabaseDevOpsPanelTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba de visibilidad de Database DevOps falló.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.DevOpsCancellationTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba de cancelación de Database DevOps falló.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.TableCopyDialectTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba de copia de tablas multimotor falló.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.TransferCompatibilityPolicyTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba de políticas de compatibilidad de transferencia falló.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp "$testClasspath;$projectRoot/build/h2-test.jar" com.nexodb.ui.TableCopyStagingTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba de staging para reemplazo de tablas falló.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.ResultNumericAlignmentTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba de alineación numérica falló.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.DiagramLayoutTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de distribución del diagrama fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.ComparisonSelectionTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de seleccion persistente fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.ConnectionFeedbackTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de resultado de conexion fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.ui.ComparisonWindowTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba de casillas en la ventana de comparacion fallo.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp "$testClasspath;$projectRoot/build/h2-test.jar" com.nexodb.ui.AdvancedDataCompareTest
if ($LASTEXITCODE -ne 0) { throw 'Falló la comparación de datos avanzada.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Dflatlaf.uiScale=2' -cp "$testClasspath;$projectRoot/build/h2-test.jar" com.nexodb.ui.MappedComparisonWindowTest
if ($LASTEXITCODE -ne 0) { throw 'Falló la prueba del informe HTML en la ventana de comparación.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp "$testClasspath;$projectRoot/build/h2-test.jar" com.nexodb.db.DataQualityServiceTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de perfil, enmascaramiento y datos de prueba fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp "$testClasspath;$projectRoot/build/h2-test.jar" com.nexodb.ui.DataQualityPanelTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas visuales del panel de calidad de datos fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp "$testClasspath;$projectRoot/build/h2-test.jar" com.nexodb.db.DataDictionaryServiceTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del diccionario de datos fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp "$testClasspath;$projectRoot/build/h2-test.jar" com.nexodb.db.MigrationServiceTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de migraciones versionadas fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp "$testClasspath;$projectRoot/build/h2-test.jar" com.nexodb.ui.DataDictionaryPanelTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas visuales del diccionario de datos fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.QueryEditSqlTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de consultas editables fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.SqlColumnCompletionTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de columnas en autocompletado fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.SqlDraftPersistenceTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de guardado de consultas fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.QueryTabsTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de aislamiento de consultas fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.SqlScriptReaderTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del lector de archivos SQL fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.SqlDocumentTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de archivos SQL y deshacer/rehacer fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.licensing.LicenseTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de licencias y autoridad cifrada fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.tools.SqlProjectServiceTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de proyectos SQL y Git fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.tools.GitHubCliMessageTest
if ($LASTEXITCODE -ne 0) { throw 'La prueba de respuestas localizadas de GitHub CLI falló.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.tools.SchemaRepositoryReaderTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del catálogo SQL del repositorio fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.SqlProjectPanelTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de la interfaz de proyectos SQL fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.BackupCatalogTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de integridad y retención de respaldos fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.CloudBackupServiceTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de transferencia cloud y restauración de prueba fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.ScheduledTaskProcessLockTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de exclusión del ejecutor externo fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.tools.ExternalTaskSchedulerTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de integración con el programador del sistema fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.tools.TaskRunnerMainTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del ejecutor independiente fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.ScheduledTasksPanelTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de la interfaz de tareas y respaldos fallaron.' }
& java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.MigrationArtifactServiceTest
if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del artefacto de migracion fallaron.' }
if (Test-Path -LiteralPath (Join-Path $projectRoot 'build/h2-test.jar')) {
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.AiSchemaContextTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del contexto de esquema para IA fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.AiAssistantContextTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del diagnostico del asistente IA fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.QueryPagingTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de paginacion fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp "$testClasspath;$projectRoot/build/h2-test.jar" com.nexodb.db.PortableBackupServiceTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de respaldos SQL multimotor fallaron.' }
    & java '-Djava.awt.headless=true' "-Dnexodb.test.h2Jar=$projectRoot/build/h2-test.jar" -cp $testClasspath com.nexodb.db.H2BackupRelationshipsTest
    if ($LASTEXITCODE -ne 0) { throw 'La restauración de relaciones y constraints H2 falló.' }
    $backupCliSqlite = Join-Path $projectRoot 'build/sqlite-test.jar'
    $backupCliOptions = @('-Djava.awt.headless=true', "-Dnexodb.test.h2Jar=$projectRoot/build/h2-test.jar")
    if (Test-Path -LiteralPath $backupCliSqlite) {
        $backupCliOptions += "-Dadisdb.sqlite.driver=$backupCliSqlite"
        & java @backupCliOptions -cp $testClasspath com.nexodb.db.SqliteBackupTriggersTest
        if ($LASTEXITCODE -ne 0) { throw 'La restauración de disparadores SQLite falló.' }
        & java @backupCliOptions -cp "$testClasspath;$projectRoot/build/lib/*" com.nexodb.db.SqliteScheduledAccessTest
        if ($LASTEXITCODE -ne 0) { throw 'La revisión de permisos y archivo de SQLite falló.' }
        & java @backupCliOptions -cp $testClasspath com.nexodb.tools.TaskCliTest
        if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de las tareas guardadas desde la CLI fallaron.' }
    }
    & java @backupCliOptions -cp $testClasspath com.nexodb.db.BackupCliTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de la CLI de respaldos fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.util.SqlProductivityTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de productividad SQL fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.QueryProfilerTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del perfilador SQL fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.DataLineageServiceTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del linaje de datos fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.NativeConnectorTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de conectores NoSQL nativos fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.MongoNativeClientTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del adaptador MongoDB fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.MongoCatalogSupportTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del catálogo MongoDB fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.tools.TeamWorkspaceServiceTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de colaboración de equipos fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.ResultQueryTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de filtros y orden global fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.StreamingExportTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de exportacion incremental fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.QueryPagingUiTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de controles de paginacion fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.ResultCellMetadataIntegrationTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de metadatos para editores de resultados fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.QueryPlanTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del plan de ejecucion fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.ExecutionPlanPanelTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de metricas y diagnostico del planner fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.QueryBatchTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de ejecución SQL fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.FederatedQueryTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de consultas entre conexiones fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.ui.ForeignKeyLookupWindowTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de seleccion de referencias fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.SqlJoinCompletionTest
    if ($LASTEXITCODE -ne 0) { throw 'La prueba de sugerencias JOIN fallo.' }
    & java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.JdbcRowLimitTest
    if ($LASTEXITCODE -ne 0) { throw 'La prueba de consultas sin limite fallo.' }
    & java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.ForeignKeyDefinitionTest
    if ($LASTEXITCODE -ne 0) { throw 'La prueba de claves foraneas fallo.' }
    & java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.ui.ForeignKeyDesignerTest
    if ($LASTEXITCODE -ne 0) { throw 'La prueba de relaciones con arrastre fallo.' }
    & java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.ui.DiagramCardSizingTest
    if ($LASTEXITCODE -ne 0) { throw 'La prueba de tamano y cierre del diagrama fallo.' }
    foreach ($scale in '1', '1.25', '1.5', '2') {
        & java '-Dnexodb.disableDraftPersistence=true' "-Dflatlaf.uiScale=$scale" "-Dnexodb.test.h2Jar=$projectRoot/build/h2-test.jar" -cp $testClasspath com.nexodb.ui.DiagramToolbarTest
        if ($LASTEXITCODE -ne 0) { throw "La barra del diagrama falló con la escala $scale." }
    }
    & java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.ui.LargeDiagramRestoreTest
    if ($LASTEXITCODE -ne 0) { throw 'La prueba de reapertura de diagramas grandes fallo.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' "-Dnexodb.test.h2Jar=$projectRoot/build/h2-test.jar" -cp $testClasspath com.nexodb.ui.DiagramAsyncExportTest
    if ($LASTEXITCODE -ne 0) { throw 'La prueba de exportación de diagramas en segundo plano falló.' }
    & java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.QueryEditIntegrationTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de escritura y transacciones fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.JoinEditIntegrationTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de edición de consultas JOIN fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.ui.QueryGridIntegrationTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de la cuadricula editable fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.ui.FederatedEditWindowTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de edición de origen fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.VisualToolsTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas del constructor visual y busqueda fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.db.CsvJobsIntegrationTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de importacion CSV y tareas fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.ComparisonAndSymbolsTest
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.ScheduledMigrationTest
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.db.RelatedTransferCheckpointTest
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp "$testClasspath;$projectRoot/build/h2-test.jar;$projectRoot/build/sqlite-test.jar" com.nexodb.db.DatabaseTableMaintenanceTest
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp "$testClasspath;$projectRoot/build/h2-test.jar" com.nexodb.db.AdvancedMigrationServiceTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de migraciones avanzadas fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp "$testClasspath;$projectRoot/build/h2-test.jar" com.nexodb.db.MigrationSandboxServiceTest
    if ($LASTEXITCODE -ne 0) { throw 'La prueba del sandbox de migraciones fallo.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp "$testClasspath;$projectRoot/build/h2-test.jar" com.nexodb.db.MigrationApprovalServiceTest
    if ($LASTEXITCODE -ne 0) { throw 'La prueba de aprobacion criptografica de migraciones fallo.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp "$testClasspath;$projectRoot/build/h2-test.jar" com.nexodb.db.SandboxProvidersTest
    if ($LASTEXITCODE -ne 0) { throw 'La prueba de proveedores de sandbox fallo.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Djava.awt.headless=true' -cp $testClasspath com.nexodb.ui.QuerySafetyTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de seguridad de consultas fallaron.' }
    & java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.ui.WorkbenchToolsWindowTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas visuales de herramientas fallaron.' }
    & java '-Dflatlaf.uiScale=2' -cp $testClasspath com.nexodb.ui.DataSearchWindowTest
    if ($LASTEXITCODE -ne 0) { throw 'La búsqueda de datos falló en una ventana compacta.' }
    & java '-Dflatlaf.uiScale=2' -cp $testClasspath com.nexodb.ui.QueryCommandBarWindowTest
    if ($LASTEXITCODE -ne 0) { throw 'La barra superior de consulta falló en una ventana compacta.' }
    & java '-Dflatlaf.uiScale=2' -cp "$testClasspath;$projectRoot/build/lib/*;$projectRoot/build/sqlite-test.jar" com.nexodb.ui.QueryEngineToolbarWindowTest
    if ($LASTEXITCODE -ne 0) { throw 'La barra de consulta no identificó el contexto del motor.' }
    & java '-Dflatlaf.uiScale=2' -cp $testClasspath com.nexodb.ui.CommandPaletteWindowTest
    if ($LASTEXITCODE -ne 0) { throw 'La revisión del centro de comandos falló.' }
    & java '-Dnexodb.disableDraftPersistence=true' '-Dflatlaf.uiScale=2' -cp $testClasspath com.nexodb.ui.DevOpsCompactWindowTest
    if ($LASTEXITCODE -ne 0) { throw 'La revisión de DevOps falló en una ventana compacta.' }
    & java '-Dnexodb.disableDraftPersistence=true' -cp $testClasspath com.nexodb.ui.ReportingToolsWindowTest
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas de integracion de reporteria, IA y planes fallaron.' }
    & java '-Dflatlaf.uiScale=2' -cp $testClasspath com.nexodb.ui.AiRequestReviewWindowTest
    if ($LASTEXITCODE -ne 0) { throw 'La revisión de solicitudes de IA falló.' }
}

