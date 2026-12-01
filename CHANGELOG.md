# Changelog

## 0.19.94 — PostgreSQL por SSH y cobertura explícita

- PostgreSQL ya lista las bases disponibles desde la carpeta **Bases de datos**, incluyendo conexiones abiertas mediante túnel SSH; se usa `pg_catalog.pg_database` en lugar de `DatabaseMetaData.getSchemas()`, que devuelve esquemas y no bases.
- Database DevOps ya marca `No verificado` cuando las columnas coinciden pero las claves e índices no fueron inspeccionados, y muestra el estado de cobertura en la barra inferior.
- `MetadataCatalog.Snapshot` expone cobertura estructurada por área y estados seguros de objetos.
- Añadida `MetadataCatalogCoverageTest` al recorrido de pruebas.

## 0.19.93 — paridad de catálogo SQLite

- `MetadataCatalog.Snapshot` expone cobertura estructurada por área y clasificación segura de objetos presentes, inexistentes, no soportados, sin permisos o no inspeccionados.
- Se añadió `MetadataCatalogCoverageTest` y se incorporó al recorrido de pruebas para evitar falsos “sin diferencias” cuando el catálogo está incompleto.

## 0.19.93 — paridad de catálogo SQLite

- El catálogo normalizado conserva si una columna es generada u oculta, sin perder esa diferencia durante comparaciones DevOps.
- SQLite usa `PRAGMA table_xinfo` para leer columnas ordinarias, generadas y ocultas; no se presenta una columna generada como idéntica a una definición incompleta del repositorio.
- Añadida `SQLiteMetadataReaderTest`, ejecutable con el controlador SQLite de laboratorio, y documentada la limitación de verificación por versión del controlador.
- Añadida la fachada `DatabaseAdapter`/`DatabaseAdapters`; Database DevOps la usa para consumir el catálogo cacheado sin duplicar lógica JDBC.
- Añadida `DatabaseAdapterTest` para comprobar identidad, capacidades teóricas y delegación del catálogo sin simular un motor.
- GitHub CLI reconoce la respuesta localizada de WinGet cuando el paquete ya está instalado y busca `gh.exe` también en los paquetes administrados por WinGet.

## 0.19.92 — siguiente entrega P0.1

- Añadido `MetadataCatalog.ReadMode` con políticas `FAST`, `ADAPTIVE`, `FULL`, `INCREMENTAL`, `ON_DEMAND` y `SNAPSHOT`.
- Añadido `ReadOptions.full()`: una comparación completa ya no omite relaciones e índices al superar 200 tablas.
- Separadas las capacidades observadas de la matriz teórica del motor; una función no se anuncia como inspeccionada sin evidencia del catálogo.
- Añadida `MetadataCatalogFullModeTest` con 201 tablas sintéticas y comprobación de recorrido completo.
- Añadidas matrices de pruebas y paridad profesional con estados de implementación y verificación separados.
- Documentada la arquitectura real del núcleo y sus límites actuales.

## 0.19.91

- Iconografía vectorial consistente en resultados, paginación, búsqueda, selección de archivos y Database DevOps.
- Explorador de objetos con ancho inicial compacto y separador redimensionable.
- Reporte de estado 0.19.91 y manifiesto de paquete reproducible.
