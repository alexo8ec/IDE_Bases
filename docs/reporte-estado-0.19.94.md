# Informe de estado de AdisDB 0.19.94

**Corte documentado:** 1 de diciembre de 2026  
**Entrega:** P0.4 — descubrimiento de bases PostgreSQL por SSH y cobertura explícita del catálogo  
**Estado:** compilación local verificada; publicación remota pendiente de que el usuario haga `add`, `commit`, `push` y `pull`  
**Paquete:** `dist/AdisDB-0.19.94-win64.zip`

## Cambios verificables

- La carpeta **Bases de datos** de PostgreSQL consulta `pg_catalog.pg_database` mediante la conexión JDBC ya abierta. Esto funciona también cuando la conexión fue creada a través de un túnel SSH, porque la consulta se ejecuta sobre el puerto local reenviado por la sesión.
- La ruta anterior enviaba la clave `databases` al cargador de objetos nativos de PostgreSQL, que devolvía una lista vacía; ahora el panel separa descubrimiento de bases y carga de objetos.
- El listado respeta `datallowconn`, excluye plantillas y exige permiso `CONNECT`, igual que el selector inicial de base.
- `MetadataCatalog.Snapshot.coverage()` distingue áreas `COMPLETE`, `INCOMPLETE`, `NOT_INSPECTED`, `PERMISSION_DENIED` y `UNSUPPORTED`.
- `Snapshot.objectState(...)` devuelve `PRESENT`, `NONEXISTENT`, `UNSUPPORTED`, `PERMISSION_DENIED` o `NOT_INSPECTED`; un nombre ausente solo se declara inexistente cuando el área fue inspeccionada por completo.
- Database DevOps deja de mostrar “Sin cambios” cuando las columnas coinciden pero las relaciones no fueron inspeccionadas; informa `No verificado` y muestra la cobertura incompleta en la barra de estado.

## Verificación ejecutada

- `build.ps1`: correcto con JDK 17.
- `MetadataCatalogCoverageTest`: correcto.
- `MetadataCatalogNativeObjectsTest`: correcto.
- `PostgresSupportTest`: contrato de descubrimiento, permisos `CONNECT`, plantillas y URL inicial; correcto en fixture JDBC.
- `package.ps1 -Channel STABLE`: generó el paquete Windows y `dist/update-manifest.json`.
- El hash del paquete se actualiza después de la compilación y debe coincidir con el manifiesto antes de distribuirlo.

## Limitaciones y siguientes pasos

- No se ejecutó todavía un laboratorio PostgreSQL real sobre SSH en esta sesión; la corrección está cubierta por código y contratos JDBC, pero la matriz real por versión, edición, driver y permisos sigue `NOT_VERIFIED`.
- Listar una base no cambia automáticamente la conexión activa a ella. Para explorar objetos de otra base PostgreSQL se debe abrir/activar una conexión con esa base; el siguiente paso es hacer explícito ese cambio en el flujo del explorador.
- CRUD, `EXPLAIN`, rollback real, sandbox de migraciones, CI/CD y pruebas gráficas siguen abiertos según la hoja de ruta.
- No se hizo `git push` ni se publicó el paquete remoto.

SHA-256 del paquete: `a2f0e1820ae6a17acf84540c8c4cd4db2c4cd232557504bf620a436ab91ae547`; coincide con `dist/update-manifest.json`, que declara el canal `STABLE` y la versión `0.19.94`.
