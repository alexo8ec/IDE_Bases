# Informe de estado de AdisDB 0.19.96

**Corte documentado:** 1 de diciembre de 2026  
**Entrega:** P0.5 — catálogo nativo PostgreSQL y Oracle por todos los esquemas visibles  
**Estado:** compilación local verificable; publicación remota pendiente de que el usuario haga `add`, `commit`, `push` y `pull`  
**Paquete:** `dist/AdisDB-0.19.96-win64.zip`

## Cambios verificables

- PostgreSQL y Oracle ya no limitan la lectura de objetos nativos al esquema actual de la sesión.
- Las funciones, procedimientos, triggers, vistas materializadas, secuencias, tipos, dominios, extensiones, packages, sinónimos y jobs se solicitan en el alcance visible del usuario cuando el adaptador y el motor los exponen.
- PostgreSQL conserva la exclusión de `pg_catalog` e `information_schema` en rutinas sin esquema explícito; Oracle conserva la frontera de permisos de las vistas `ALL_*`.
- El snapshot normalizado mantiene el propietario/esquema de cada objeto, por lo que la huella y la comparación no mezclan objetos con el mismo nombre en namespaces distintos.
- La lectura sigue siendo de solo lectura; no se ejecutan escrituras, elevaciones de privilegios ni cambios de contexto de la conexión.

## Verificación ejecutada

- `build.ps1`: correcto con JDK 17.
- `MetadataCatalogNativeObjectsTest`: correcto; conserva objetos de dos esquemas visibles y verifica que las consultas nativas PostgreSQL no añadan un filtro accidental por esquema.
- `MetadataCatalogTest`: correcto.
- `PostgresRoutineAdapterTest`: correcto.
- `OracleRoutineAdapterTest`: correcto.
- `DatabaseAdapterTest`, `MetadataCatalogCoverageTest`, `SchemaMetadataReaderTest`, `ThreeWaySchemaDiffTest` y `DatabaseDevOpsPanelTest`: correctos.
- `PackagedVersionTest`: correcto para el JAR generado con 0.19.96.
- `package.ps1 -Channel STABLE`: paquete Windows y `dist/update-manifest.json` generados localmente.

## Limitaciones y siguientes pasos

- No se ejecutó todavía un laboratorio PostgreSQL u Oracle real con versiones, ediciones y permisos fijados; la matriz real continúa `NOT_VERIFIED`.
- La lectura amplia depende de lo que el usuario pueda consultar: un objeto fuera de `ALL_*`, bloqueado por RLS o restringido por permisos no se puede afirmar como inexistente.
- MongoDB continúa con su explorador nativo separado del catálogo relacional normalizado; CRUD, Explain, edición documental y pruebas reales siguen pendientes.
- Siguen abiertos el sandbox de migraciones, CI/CD con despliegues controlados, CLI/MCP estable y pruebas gráficas completas.
- No se hizo `git add`, `commit`, `push` ni publicación remota; el paquete queda preparado para que el usuario lo incorpore al repositorio.

SHA-256 del paquete: `PENDIENTE_DE_GENERAR`; debe coincidir con `dist/update-manifest.json` después de ejecutar el empaquetado.

El manifiesto toma automáticamente los primeros cambios del encabezado correspondiente en `CHANGELOG.md`, limpiando Markdown para que la ventana **Novedades de esta versión** muestre el trabajo real de esta entrega.
