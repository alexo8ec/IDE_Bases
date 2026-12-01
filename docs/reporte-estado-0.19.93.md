# Informe de estado de AdisDB 0.19.93

**Corte documentado:** 1 de diciembre de 2026  
**Entrega:** P0.3 — catálogo nativo observado, adaptadores y exploración MQL de MongoDB
**Estado:** compilación local verificada; publicación remota pendiente de autorización y verificación  
**Paquete:** `dist/AdisDB-0.19.93-win64.zip`

## Cambios verificables

- `SchemaMetadataReader.ColumnDef` conserva las marcas `generated` y `hidden`, manteniendo compatibilidad con el constructor anterior.
- Para SQLite, la lectura de columnas usa `PRAGMA table_xinfo` en lugar de depender únicamente de `DatabaseMetaData.getColumns`.
- Las columnas generadas SQLite se clasifican como generadas pero visibles; las columnas ocultas nativas conservan la marca `hidden`.
- `DatabaseDevOpsPanel` incorpora esas marcas en la comparación de columnas para no informar como equivalentes dos estructuras diferentes.
- `SQLiteMetadataReaderTest` crea una tabla con columna generada en el controlador de laboratorio y valida que la lectura conserve las columnas ordinarias y la columna generada.
- `DatabaseAdapter` y `DatabaseAdapters` establecen una frontera común real para catálogo y administración; `DatabaseDevOpsPanel` consume el adaptador JDBC cacheado sin cambiar su comportamiento.
- `DatabaseAdapterTest` verifica la identidad `jdbc/mysql`, la delegación del catálogo y la separación entre capacidades observadas y soportadas.
- La fachada de adaptadores expone listados nativos de tablas, vistas, rutinas y objetos específicos para PostgreSQL, Oracle y SQL Server; un grupo aún no implementado devuelve `SQLFeatureNotSupportedException` en lugar de una lista vacía ambigua.
- El explorador nativo MongoDB incorpora filtro MQL, proyección, ordenamiento, paginación, listado de índices y agregaciones BSON; CRUD, `explain` y pruebas contra servidor siguen pendientes.
- El instalador de GitHub CLI reconoce respuestas de WinGet en español e inglés y amplía la búsqueda de `gh.exe` a las rutas de paquetes de WinGet, `Program Files` y el `PATH` capturado por la aplicación.
- El workflow de publicación acepta `NIGHTLY`, `BETA` y `STABLE`; cada manifiesto declara el canal, conserva las rutas históricas de `STABLE` y aísla los canales de prueba en `dist/channels/<canal>`.

## Verificación ejecutada

- `build.ps1`: correcto con JDK 17.
- `SQLiteMetadataReaderTest`: correcto con `build/sqlite-test.jar`.
- Contratos dirigidos con JDK 17: `DatabaseAdapterTest`, `PostgresRoutineAdapterTest`, `OracleRoutineAdapterTest`, `MongoNativeClientTest` y `MongoCatalogSupportTest` correctos.
- `MetadataCatalogNativeObjectsTest` confirma que rutinas, vistas materializadas y secuencias nativas de PostgreSQL entran en el snapshot y sus capacidades observadas.
- `MetadataCatalogCoverageTest` confirma que el snapshot distingue objeto presente, inexistente (solo con área completa), no soportado y no inspeccionado; no convierte una lista vacía en una afirmación de ausencia.
- La prueba SQLite usa un archivo local creado previamente por el controlador; la aplicación no crea archivos faltantes por sí misma.
- La verificación contra todas las versiones SQLite y todos los controladores compatibles sigue `NOT_VERIFIED`.
- La suite completa y las pruebas gráficas no se declaran aprobadas por esta entrega; las pruebas headless no sustituyen una sesión UI real.
- `SqlProjectServiceTest` quedó bloqueada en este entorno por el proceso Git/MSYS (`NtCreateDirectoryObject`); `GitHubCliMessageTest` sí valida aisladamente la corrección de WinGet.
- La suite completa se detuvo en `AiClientTest` porque el entorno restringido no permite abrir una conexión loopback; las pruebas ejecutadas antes de ese punto pasaron.

## Limitaciones y siguiente paso

- La expresión SQL de una columna generada todavía no se normaliza desde `table_xinfo`; SQLite no la devuelve en esa pragma. La siguiente iteración debe leerla de forma segura desde `sqlite_master` sin alterar comentarios ni literales.
- `PRAGMA index_xinfo`, WAL, FTS5, R-Tree, tablas STRICT, ATTACH/DETACH y backup consistente siguen pendientes de pruebas y rutas específicas.
- Los adaptadores de PostgreSQL, Oracle, MongoDB y SQL Server continúan parcialmente cubiertos y requieren laboratorios por versión, edición y permisos antes de marcar capacidades como verificadas.
- Los estados de cobertura ya están disponibles en el núcleo del catálogo; todavía falta mostrarlos de forma integrada en Database DevOps, CLI y MCP.
- La selección de canal está comprobada por sintaxis y por generación de un manifiesto sintético; todavía no se ha ejecutado un workflow remoto ni se declara publicada ninguna carpeta de canal.

SHA-256 del paquete: `55f18c2cf230c9a76485bc6d047443b9c6b940a9fe26ce3f3b2b6fe8b56c1867` y coincide con `dist/update-manifest.json`; el manifiesto declara `STABLE`. La publicación en GitHub no se ejecuta automáticamente.
