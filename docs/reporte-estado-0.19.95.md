# Informe de estado de AdisDB 0.19.95

**Corte documentado:** 1 de diciembre de 2026  
**Entrega:** P0.4 — descubrimiento y activación de bases PostgreSQL por SSH  
**Estado:** compilación local verificable; publicación remota pendiente de que el usuario haga `add`, `commit`, `push` y `pull`  
**Paquete:** `dist/AdisDB-0.19.95-win64.zip`

## Cambios verificables

- La carpeta **Bases de datos** de PostgreSQL consulta `pg_catalog.pg_database` mediante la conexión JDBC ya abierta. Esto funciona también cuando la conexión fue creada a través de un túnel SSH, porque la consulta se ejecuta sobre el puerto local reenviado por la sesión.
- El listado respeta `datallowconn`, excluye plantillas y exige permiso `CONNECT`; una base sin permiso no se presenta como disponible.
- Las bases descubiertas ya no se tratan como esquemas de la sesión actual. Al elegir **Usar esta base**, AdisDB reconstruye la URL PostgreSQL desde el perfil persistido, vuelve a levantar el túnel SSH cuando corresponde y abre una sesión JDBC apuntando a la base seleccionada.
- La sesión anterior solo se reemplaza después de conectar correctamente. Si la conexión nueva falla o se cancela la contraseña, la base anterior permanece activa.
- Al seleccionar o expandir una base distinta, el explorador informa que debe activarse antes de leer objetos. Así se evita mezclar tablas, resultados, metadatos o conteos de la base anterior.
- Después de la activación se refresca el árbol de objetos, se actualiza el contexto de consulta y se conserva el perfil de conexión original.
- `MetadataCatalog.Snapshot.coverage()` distingue áreas `COMPLETE`, `INCOMPLETE`, `NOT_INSPECTED`, `PERMISSION_DENIED` y `UNSUPPORTED`; Database DevOps no muestra “Sin cambios” cuando la cobertura es insuficiente.

## Verificación ejecutada

- `build.ps1`: correcto con JDK 17.
- `PostgresSupportTest`: correcto para URL inicial, descubrimiento, permiso `CONNECT`, plantillas y selección de una base con caracteres especiales.
- `MetadataCatalogCoverageTest`: correcto.
- `MetadataCatalogNativeObjectsTest`: correcto.
- `DatabaseDevOpsPanelTest`: correcto.
- `PackagedVersionTest`: correcto para el JAR generado con 0.19.95.
- `package.ps1 -Channel STABLE`: paquete Windows y `dist/update-manifest.json` generados localmente.

## Limitaciones y siguientes pasos

- No se ejecutó todavía un laboratorio PostgreSQL real sobre SSH en esta sesión; la ruta está cubierta por contratos JDBC y compilación, pero la matriz real por versión, edición, driver y permisos continúa `NOT_VERIFIED`.
- El cambio de base requiere que el perfil SSH esté guardado para poder reconstruir el túnel. Si el perfil no existe o no se puede recuperar, AdisDB mantiene la sesión actual y muestra una advertencia.
- CRUD, `EXPLAIN`, rollback real, sandbox de migraciones, CI/CD y pruebas gráficas siguen abiertos según la hoja de ruta.
- No se hizo `git add`, `commit`, `push` ni publicación remota; el paquete queda preparado para que el usuario lo incorpore al repositorio.

SHA-256 del paquete: `c64c948b6971ee1fbe9e0d37530fe541ae4e9f97eba8b45121a1ae24220653b2`; coincide con `dist/update-manifest.json` y con el archivo ZIP local.

El manifiesto de esta versión toma automáticamente los primeros cambios del encabezado correspondiente en `CHANGELOG.md`, limpiando el formato Markdown para que la ventana **Novedades de esta versión** muestre texto legible. Las futuras entregas conservarán este comportamiento mientras mantengan una entrada versionada en el changelog.
