# Informe de estado de AdisDB 0.19.93

**Corte documentado:** 1 de diciembre de 2026  
**Entrega:** P0.2 — metadatos SQLite generados/ocultos  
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
- El instalador de GitHub CLI reconoce respuestas de WinGet en español e inglés y amplía la búsqueda de `gh.exe` a las rutas de paquetes de WinGet.

## Verificación ejecutada

- `build.ps1`: correcto con JDK 17.
- `SQLiteMetadataReaderTest`: correcto con `build/sqlite-test.jar`.
- La prueba SQLite usa un archivo local creado previamente por el controlador; la aplicación no crea archivos faltantes por sí misma.
- La verificación contra todas las versiones SQLite y todos los controladores compatibles sigue `NOT_VERIFIED`.
- La suite completa y las pruebas gráficas no se declaran aprobadas por esta entrega; las pruebas headless no sustituyen una sesión UI real.
- `SqlProjectServiceTest` quedó bloqueada en este entorno por el proceso Git/MSYS (`NtCreateDirectoryObject`); `GitHubCliMessageTest` sí valida aisladamente la corrección de WinGet.

## Limitaciones y siguiente paso

- La expresión SQL de una columna generada todavía no se normaliza desde `table_xinfo`; SQLite no la devuelve en esa pragma. La siguiente iteración debe leerla de forma segura desde `sqlite_master` sin alterar comentarios ni literales.
- `PRAGMA index_xinfo`, WAL, FTS5, R-Tree, tablas STRICT, ATTACH/DETACH y backup consistente siguen pendientes de pruebas y rutas específicas.
- Los adaptadores de PostgreSQL, Oracle, MongoDB y SQL Server continúan parcialmente cubiertos y requieren laboratorios por versión, edición y permisos antes de marcar capacidades como verificadas.

SHA-256 del paquete: `9e729216ce2a1184d0f4995fdc1e9c8955cc06618f5ca25e1f58b22e4e2d9f4d` y coincide con `dist/update-manifest.json`. La publicación en GitHub no se ejecuta automáticamente.
