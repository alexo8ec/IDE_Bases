# AdisDB — Matriz real de capacidades por motor

**Corte local 0.19.143.** Los escenarios y sus versiones se registran en la matriz de pruebas. [Matriz de pruebas](TEST_MATRIX.md)

| Motor | Evidencia observada | Alcance pendiente |
|---|---|---|
| MySQL 8.4.3 y 8.4.13 | Aplicación, verificación y compensación en Docker. Reanudación con 50 002 filas y escrituras concurrentes en MySQL Community 8.4.13. Recuperación tras el cierre abrupto del proceso verificada en 0.19.143. | Variantes de rutinas, permisos, respaldos y recuperación por versión |
| MariaDB 11.4.3 y 12.3.3 | Docker y laboratorio temporal de transferencia, respaldo y restauración | Cobertura de ediciones, roles y operaciones programadas en distintas versiones |
| PostgreSQL 16.4 y 16.9 | Docker, índices funcionales con filtro y columnas incluidas, CHECK, JDBC, reconexión, respaldo y restauración | RLS, publicaciones, perfiles TLS/SSH por instalación y matriz completa de permisos |
| SQL Server 16.00.4145 y 17.0.4025.3 | Docker, índices filtrados con columnas incluidas, CHECK, respaldo y restauración. SQL Server 16.00.4145 verificó la reanudación con identidad y clave compuesta en Docker. SQL Server LocalDB 17 verificó el cierre abrupto del proceso. | Repetir el cierre abrupto en Docker. Ampliar Agent, Query Store, índices especializados y roles restringidos. |
| Oracle Free 23.5 | Migración, compensación con huella y restauración en Docker verificadas en 0.19.138. La prueba de reanudación de 0.19.142 falló con `ORA-08177`. | Repetir el ensayo en Docker con el bloqueo por lote de 0.19.143 y ampliar las pruebas de privilegios. |
| H2 / SQLite | Laboratorios locales y ensayos de restauración por CLI en bases desechables. H2 2.4.240 conservó claves compuestas y restricciones únicas. SQLite JDBC 3.51.0.0 conservó disparadores de tablas y vistas y verificó la integridad referencial. | Variantes de almacenamiento, permisos y cobertura de SQLite WAL/FTS. [Pruebas](TEST_MATRIX.md#019153--disparadores-sqlite-y-ensayos-de-restauración) |

[Detalle de los laboratorios](REAL_ENGINE_LABS.md)

Esta matriz separa lo que está implementado, lo que está parcialmente cubierto y lo que todavía debe verificarse contra una instancia real. Las imágenes de referencia no se consideran una fuente de capacidades: solo orientan la presentación visual.

Estados usados: `IMPLEMENTED`, `PARTIAL`, `MISSING`, `UNSUPPORTED` y `NOT_VERIFIED`.

## Criterios de lectura

- Las versiones y ediciones dependen del driver y de los permisos de la conexión; una fila no significa que la capacidad exista en todas las instalaciones.
- `IMPLEMENTED` significa que existe una ruta de código comprobable en esta entrega; la prueba contra un servidor real se indica por separado.
- No se ocultan limitaciones del motor. SQLite, por ejemplo, no expone usuarios, roles ni procedimientos almacenados nativos.

## Matriz de cobertura actual

| Motor | Funcionalidad | Versiones / ediciones | Dependencias | Permisos o condiciones | Estado actual | Prueba real | Archivos responsables | Pendiente |
|---|---|---|---|---|---|---|---|---|
| MySQL | Conexión, metadatos, tablas, vistas y edición de datos | 5.7+ / Community y comerciales | JDBC MySQL | `SELECT`; escritura para DML | `PARTIAL` | Parcial | `JdbcSession`, `SchemaObjectLister`, `TableWorkbenchPanel` | Matriz fina por versión y permisos |
| MySQL | Procedimientos, funciones, triggers y eventos | 5.7+; eventos requieren Event Scheduler | JDBC MySQL + `INFORMATION_SCHEMA` | `SELECT` sobre `ROUTINES`, `TRIGGERS`, `EVENTS`; DDL según objeto | `PARTIAL` | Contrato del adaptador verificado; laboratorio real pendiente | `SchemaObjectLister`, `JdbcDatabaseAdapter`, `MetadataCatalog` | Diseñadores visuales y casos de parámetros |
| MySQL / MariaDB | Particiones de tablas | 5.7+ / 10.x+ | `INFORMATION_SCHEMA.PARTITIONS` | `SELECT` sobre el catálogo | `PARTIAL` | Contrato SQL verificado; laboratorio real pendiente | `SchemaObjectLister`, `JdbcDatabaseAdapter`, `MetadataCatalog` | Subparticiones, expresiones completas y permisos por versión |
| MariaDB | Conexión, metadatos, rutinas, triggers y eventos compatibles | 10.x+ | JDBC MariaDB + `INFORMATION_SCHEMA` | Depende de `INFORMATION_SCHEMA` y privilegios | `PARTIAL` | Contrato compartido verificado; laboratorio real pendiente | `JdbcSession`, `SchemaObjectLister`, `JdbcDatabaseAdapter`, `MetadataCatalog` | Adaptador independiente y diferencias MariaDB/MySQL |
| SQL Server | Bases, esquemas, tablas, vistas y explorador por categorías | 2016+ / Developer, Express, Standard, Enterprise | JDBC Microsoft SQL Server | `VIEW DEFINITION` y permisos del esquema | `PARTIAL` | Parcial | `SchemaObjectLister`, `MainFrame` | Pruebas por edición y caché diferida |
| SQL Server | Procedimientos, funciones, triggers, `GO` y definición T-SQL | 2016+ | JDBC Microsoft SQL Server | `CREATE`/`ALTER` en esquema; `VIEW DEFINITION` | `PARTIAL` | Parcial | `StoredObjectService`, `StoredProgramScript`, `StoredObjectEditorPanel` | TVF completa, Agent, Service Broker guiado |
| SQL Server | Query Store, sesiones, bloqueos y planes gráficos | Según edición y configuración | DMV / Query Store habilitado | Permisos DMV y configuración del servidor | `PARTIAL` | No verificada | `ServerMonitorPanel`, `ExecutionPlanPanel` | XML/gráfico completo y pruebas reales |
| PostgreSQL | Conexión, descubrimiento y activación de bases (incluido túnel SSH), esquemas, tablas, vistas, vistas materializadas, secuencias, tipos, dominios, extensiones, triggers, funciones y procedimientos con firma en todos los esquemas visibles | 12+ | JDBC PostgreSQL + `pg_catalog` | `pg_catalog`, `information_schema`, permiso `CONNECT` por base | `PARTIAL` | JDBC, catálogo e inspecciones PostgreSQL 16.x verificados. SSH probado en un laboratorio de extremo independiente | `JdbcSession`, `PostgresSupport`, `SchemaObjectLister`, `MetadataCatalog`, `MainFrame` | RLS, publicaciones, mantenimiento y pruebas reales por permisos |
| PostgreSQL | Particiones declarativas y jerarquía padre/hijo | 10+ | `pg_inherits`, `pg_class`, `pg_namespace` | Lectura de catálogos visibles | `PARTIAL` | Contrato SQL verificado; laboratorio real pendiente | `SchemaObjectLister`, `JdbcDatabaseAdapter`, `MetadataCatalog` | Límites, particiones multinivel y permisos reales |
| SQLite | Archivos, tablas, vistas, índices, triggers y edición segura | SQLite 3.x según driver | Driver SQLite + `sqlite_master` | Archivo escribible; foreign keys según `PRAGMA` | `PARTIAL` | Archivo temporal con triggers, respaldo e importación verificados | `JdbcSession`, `SchemaObjectLister`, `JdbcDatabaseAdapter`, `MetadataCatalog`, `TableWorkbenchPanel` | `table_xinfo`, WAL, FTS, backup consistente |
| SQLite | Usuarios, roles, procedimientos almacenados y eventos de servidor | No nativo | — | No aplica | `UNSUPPORTED` | No aplica | Adaptador SQLite | No presentar estas opciones en el explorador |
| MongoDB | Conexión documental, bases, colecciones, lectura BSON, MQL y explorador nativo | 5+ según driver | Driver MongoDB nativo / Atlas SQL JDBC | URI, TLS y roles MongoDB | `PARTIAL` | URI, límites, snapshot acotado, filtro/proyección/ordenamiento/paginación, índices, agregación, menú contextual y compilación verificadas; servidor real pendiente | `MongoNativeClient`, `MongoCatalogSupport`, `NativeDataExplorerPanel`, `MainFrame`, `JdbcSession` | CRUD, Explain, edición de documentos y pruebas reales |
| Oracle | Conexión, esquemas, tablas, vistas, vistas materializadas, PL/SQL, packages, secuencias, sinónimos, tipos, jobs, triggers y rutinas nativas en todos los propietarios visibles | 19c+ según driver/licencia | JDBC Oracle + `ALL_PROCEDURES`/`ALL_ARGUMENTS` | `USER_*`, `ALL_*`, `DBA_*` según permisos | `PARTIAL` | Conexión y SQL básico en Oracle 23.5. La cobertura de objetos avanzados sigue parcial | `JdbcSession`, `SchemaObjectLister`, `MetadataCatalog`, `MainFrame` | PDB, Data Pump, DBMS_XPLAN y pruebas reales por permisos |
| Oracle | Particiones de tablas visibles para el usuario | 19c+ según driver/licencia | `ALL_TAB_PARTITIONS` | Privilegios de lectura `ALL_*` | `PARTIAL` | Contrato SQL verificado; laboratorio real pendiente | `SchemaObjectLister`, `JdbcDatabaseAdapter`, `MetadataCatalog` | Subparticiones, intervalos y pruebas por PDB/permisos |
| JDBC relacional | Copia de tabla entre conexiones | MySQL/MariaDB, PostgreSQL, SQL Server, Oracle, SQLite y H2 | Metadatos JDBC y permisos DDL/DML en destino | Lectura en origen; creación/escritura en destino | `PARTIAL` | Traducción de tipos y defaults verificada por `TableCopyDialectTest`; servidor real por motor pendiente | `TableCopyDialog` | Tipos propietarios, índices, triggers, particiones, rutinas y permisos |

## Capacidades transversales

| Área | Estado | Evidencia / archivos | Pendiente de verificación |
|---|---|---|---|
| Conexiones, reconexión, perfiles y selección de base | `PARTIAL` | `ProfileStore`, `MainFrame`, `JdbcSession` | SSL/TLS y SSH por motor |
| Contexto de catálogo y guardado con `DEFAULT` | `IMPLEMENTED` | `JdbcDatabaseContext`, `QueryPanel`, `QueryResultPanel`, `QueryEditSupport` | Pruebas reales por controlador y permisos |
| Frontera de adaptadores y listados nativos | `PARTIAL` | `DatabaseAdapter`, `JdbcDatabaseAdapter`, `SchemaObjectLister`, `SchemaCatalogAdapterTest`, `PartitionCatalogAdapterTest` | Separar adaptadores de conexión no JDBC y verificar cada grupo contra versiones/permisos reales |
| Explorador diferido, búsqueda, actualización y menús por motor | `PARTIAL` | `MainFrame`, `SchemaObjectLister`, `MongoCatalogSupport` | Carga bajo demanda completa y cancelación por nodo |
| Editor SQL, pestañas, historial, resultados y cancelación | `PARTIAL` | `QueryPanel`, `SqlEditor` | Separador procedural completo para todos los dialectos |
| Edición directa, inserción, paginación y SQL seguro | `PARTIAL` | `TableWorkbenchPanel`, `DataEditorPanel`, `QueryResultPanel`, `QueryEditSupport` | Casos sin clave, tipos binarios, JSON/BSON y pruebas de concurrencia |
| Diseñador visual de tablas y columnas | `PARTIAL` | `VisualDatabasePanel`, `TableDesignPanel`, `CreateTableDefinition` | Confirmar por motor la introspección de defaults, computed/generated, índices, claves y opciones de versión |
| Temas, paneles redimensionables y áreas de trabajo | `IMPLEMENTED` | `ThemeManager`, `UiDesign`, `MainFrame` | Pruebas visuales automatizadas en todos los monitores |
| Git/GitHub visual | `PARTIAL` | `SqlProjectPanel`, `SqlProjectService`, `QueryPanel`, `GitProjectAutomation`, `MigrationPanel`, `SchemaCompareDialog`, `DataCompareDialog` | Selección de filas individuales, resolución visual de conflictos, runner CI/CD por motor y pruebas remotas con permisos reales |
| Database DevOps | `PARTIAL` | `DatabaseDevOpsPanel`, `ThreeWayReviewPanel`, `SchemaMetadataReader`, `MetadataCatalog`, `MetadataDependencyReader`, `ThreeWaySchemaDiff`, `MigrationSandboxService`, `MigrationApprovalService`, `MigrationEnvironmentPolicy`, `MigrationDeploymentDialog`, `MigrationEnvironmentStore`, `MigrationPanel`, `SandboxProviders`, `JdbcSession`, `SqlProjectService` | La ejecución rechaza artefactos protegidos sin aprobación válida o con motor distinto, persiste el perfil destino sin secretos, bloquea vínculos no abiertos, aplica compuertas de solo lectura y confirmación reforzada en producción, prepara automáticamente el laboratorio privado y puede crear laboratorios Docker aislados para cinco motores; hay evidencia de cuatro motores en Docker y falta la recuperación completa de Oracle y la cobertura por roles |
| Importación/exportación y respaldos | `PARTIAL` | `DataExporter`, paneles de herramientas | Detección/versionado de herramientas nativas |
| Diagramas, comparación, migración y generador visual | `PARTIAL` | `VisualDatabasePanel`, `DiagramLayout`, `ForeignKeyDefinition`, servicios de comparación | Relaciones completas, scripts destructivos y mapeo entre motores; la navegación base para diagramas grandes ya está disponible |
| Actualizaciones, licencias y notificaciones | `PARTIAL` | `UpdateService`, `NotificationCenter`, `LicenseDialog`, `ThemeManager` | Firma verificable del manifiesto, actualización completa por sistema operativo y preferencias editoriales persistentes |
| Seguridad y confirmaciones destructivas | `PARTIAL` | `SecretStore`, `Confirmations`, `ThemeManager` | Auditoría ampliada, TLS estricto y pruebas de permisos mínimos por motor |

## Plan de verificación

1. Ejecutar la matriz contra instancias fijadas de MySQL, MariaDB, SQL Server Developer, PostgreSQL, SQLite, MongoDB y Oracle Free.
2. Ejecutar la matriz real por versión, edición, driver, permisos y extensiones en cada conexión; 0.19.83 registra los hechos JDBC no destructivos, pero no declara como concedida una escritura que no se haya verificado.
3. Convertir una fila a `IMPLEMENTED` solo después de verificar lectura, creación, modificación, error esperado y liberación de recursos.
4. Mantener las capacidades específicas detrás de adaptadores; el editor no debe inventar SQL de otro motor.
5. Repetir las pruebas con permisos de solo lectura, DDL, DML y administración para distinguir “no soportado” de “sin permiso”.

