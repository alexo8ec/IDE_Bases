# AdisDB — estado de implementación

## 0.19.223 — Exportación completa de consultas

- Exportar desde la cuadrícula vuelve a leer todas las filas de un SELECT reproducible o de las ramas de UNION ALL entre conexiones, desde el origen y con progreso acumulado. La operación usa lecturas auxiliares, conserva los límites del SQL y publica el archivo al completar.
- Excel crea hojas adicionales al alcanzar 1.048.575 datos por hoja y repite los encabezados. Las exportaciones de gran volumen pueden terminar sin el tiempo máximo general de las consultas interactivas.
- Dos servidores MariaDB desechables con cuentas de solo lectura verificaron 2.100.000 filas en CSV con un heap de 128 MB. Se comprobó la cancelación en una rama posterior, la conservación del archivo anterior, la repetición y la exportación desde la última página. [Matriz de pruebas](docs/TEST_MATRIX.md#019223--exportación-completa-de-consultas).

## 0.19.222 — Paginación y edición entre conexiones

- La cuadrícula de UNION ALL conserva un paginador de las conexiones originales. Cada página se lee en segundo plano y el conteo y la última página abarcan todas las ramas. Las consultas de una tabla con clave primaria identificable reciben un orden por clave.
- Las filas conservan el origen JDBC y una clave primaria verificada. Editar origen presenta los campos físicos de la fila, valida la revisión de la sesión y guarda en el servidor correspondiente mediante el mecanismo de escritura de cuadrícula existente.
- Las pruebas de paginación, conteo y edición pasaron en H2 y en dos servidores MariaDB desechables. El diálogo de edición se verificó tras ordenar la cuadrícula. Los seis paquetes y manifiestos de escritorio están preparados en `dist`. [Matriz de pruebas](docs/TEST_MATRIX.md#019222--paginación-y-edición-entre-conexiones).

## 0.19.221 — Consultas entre conexiones y edición múltiple

- El editor reconoce conexiones abiertas en SELECT y UNION ALL, enruta cada rama a una sesión auxiliar de solo lectura y entrega una cuadrícula combinada de resultados cargados. La sintaxis y el alcance están en el [manual de uso](README.md#consultas-entre-conexiones-y-edición-múltiple).
- Ctrl+D y Cmd+D permiten añadir ocurrencias exactas y editar simultáneamente las selecciones. Los cambios usan el historial de Deshacer y Rehacer del editor.
- Se verificaron las consultas en dos servidores MariaDB independientes, H2 y SQLite, y la edición múltiple. Los seis paquetes de escritorio y manifiestos estables de la 0.19.221 están en las rutas rastreadas de `dist`. Windows pasó la prueba de arranque y los cuatro paquetes Linux/macOS pasaron la verificación de contenido y arquitectura. [Matriz de pruebas](docs/TEST_MATRIX.md#019221--consultas-entre-conexiones-y-edición-múltiple).

## 0.19.220 — Verificación del contenido de los respaldos

- MySQL y MariaDB muestran el total de tablas y filas en la primera página, detallan las filas por tabla e identifican las tablas vacías. La revisión del archivo resume las creaciones e inserciones y bloquea respaldos de AdisDB con tablas eliminadas sin recrear.

## 0.19.219 — Respaldos SQL

- MySQL y MariaDB incluyen DROP por defecto al exportar estructura. Se crean las tablas antes de los índices secundarios y las claves foráneas. Solo datos conserva las tablas. La exportación muestra el porcentaje y el tiempo restante estimado.

## 0.19.218 · Entrega para el actualizador

- Los seis paquetes locales se recompilaron y verificaron. Windows completó los ensayos de actualización desde 0.19.216 y 0.19.217. [Pruebas de entrega](docs/TEST_MATRIX.md#019218--entrega-para-el-actualizador)
- Los paquetes y manifiestos de escritorio de 0.19.218 están preparados localmente en las rutas rastreadas de `dist`. La publicación oficial depende de que GitHub complete la prueba nativa de Apple Silicon. [Ejecución de publicación](https://github.com/alexo8ec/IDE_Bases/actions/runs/49327520840)

## 0.19.217 · Modo de edición al recargar

- La cuadrícula conserva el modo de edición al recargar cuando la sesión, la transacción y la tabla coinciden con la revisión vigente. Cancelar el descarte conserva los cambios pendientes. [Pruebas](docs/TEST_MATRIX.md#019217--modo-de-edición-al-recargar)
- La compilación local incluye seis paquetes de escritorio versionados. Windows verificó la cuadrícula y la actualización desde 0.19.216. [Paquetes locales](build/release-019217/stage-delivery/SHA256SUMS.txt)

## 0.19.216 · Cierre del área de trabajo

- La X de la última consulta cierra el área tras resolver los cambios pendientes. La barra superior permite ocultar y reabrir el área y conservar las pestañas abiertas.
- Los seis paquetes de escritorio y sus manifiestos se verificaron y quedaron en `dist`. Windows probó el cierre y la reapertura con el paquete portable y completó la transición desde 0.19.215. [Pruebas de entrega](docs/TEST_MATRIX.md#019216--cierre-del-área-de-trabajo)

## 0.19.215 · Cierre local de la revisión

- La entrega de escritorio incluye instalador y portable Windows x64, DEB Linux x64 y ARM64 y ZIP macOS Intel y Apple Silicon. Los seis paquetes y sus manifiestos están en los nombres rastreados de `dist`. Windows pasó las pruebas gráficas y la transición desde 0.19.214. Debian pasó el arranque y los 16 escenarios gráficos en cada arquitectura con el JAR incluido. En macOS se verificaron el contenido, la arquitectura y el manifiesto del candidato. [Pruebas de entrega](docs/TEST_MATRIX.md#019215--candidato-de-escritorio)
- La revisión agrega renombrado por catálogo en SQL Server, tipos espaciales y jerárquicos, tipos polimórficos de PostgreSQL y controles de permisos e identidad al programar migraciones. La madurez global documentada es **8,10/10**. Los siguientes criterios se mantienen en el registro de aceptación, incluida la ejecución nativa en macOS y la firma pública. [Evaluación](ADISDB_EXCELLENCE_SCORECARD.md) · [Criterios pendientes](docs/CRITERIOS_PENDIENTES.md)

## En desarrollo · Renombrado entre bases de SQL Server

- La revisión de funciones reconoce referencias que incluyen la base. Cada archivo parte de la base activa y los `USE` explícitos cambian el ámbito de las llamadas posteriores. El cambio conserva el prefijo de cada referencia y se limita a la función verificada. Los cambios condicionales de contexto, los servidores vinculados y las directivas de conexión de SQLCMD requieren revisión previa. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--renombrado-entre-bases-de-sql-server)
- El script de retiro revalida el acceso y las dependencias en las bases consumidoras identificadas en el proyecto. La revisión de consumidores fuera del proyecto sigue formando parte del despliegue. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--renombrado-entre-bases-de-sql-server)

## En desarrollo · Tipos espaciales y jerárquicos de SQL Server

- La ayuda de firmas reconoce los retornos de constructores, conversiones y métodos sobre `geometry`, `geography` y `hierarchyid`. Conserva la identidad de estos tipos del sistema al consultar funciones de otra base y aplica el permiso efectivo de lectura para los métodos de columnas. Las expresiones de prueba que SQL Server analiza para obtener los metadatos se generan con valores nulos tipados. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--tipos-espaciales-y-jerárquicos-de-sql-server)

## En desarrollo · Firmas polimórficas en PostgreSQL

- La ventana de firmas muestra el tipo concreto que devuelve una función polimórfica al combinar argumentos compatibles. Usa los tipos y permisos del catálogo y considera arreglos, argumentos con nombre, parámetros variádicos, enumeraciones, rangos y multirangos. Conserva como candidatas las llamadas ambiguas y las que dependen de valores que el editor desconoce. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--firmas-polimórficas-en-postgresql)
- El renombrado entre archivos reconoce ese tipo en una llamada interna a una función incorporada y calificada con `pg_catalog`. Si resolver una llamada depende de un nombre interno sin esquema, el renombrado pide resolver la referencia antes de cambiar archivos. [Renombrado verificado](docs/TEST_MATRIX.md#en-desarrollo--firmas-polimórficas-en-postgresql)

## En desarrollo · Sobrecargas con arreglos en PostgreSQL

- El editor resuelve arreglos PostgreSQL con tipos numéricos mezclados, valores nulos, tipos de dominio y constructores anidados. La misma inferencia se aplica a expresiones `CASE` y `COALESCE` que devuelven arreglos y al renombrado por firma de un proyecto SQL. Los casos sin un tipo compatible verificable requieren un argumento tipado explícitamente. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--sobrecargas-con-arreglos-en-postgresql)

## En desarrollo · Identidad y escritura en migraciones de SQLite

- Las tareas SQLite comprueban la escritura efectiva del archivo y el modo `query_only` antes de escribir. La comparación conserva el modo de solo lectura. La aprobación y el registro por lotes incluyen la identidad física del archivo, lo que obliga a revisar de nuevo al restaurar o sustituir un archivo en la misma ruta. La revisión informa cuando el sistema de archivos no ofrece un identificador verificable. Las aprobaciones SQLite guardadas con el formato anterior requieren revisión. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--identidad-y-escritura-en-migraciones-de-sqlite)

## En desarrollo · Permisos en migraciones programadas de H2

- Las recetas de H2 comprueban lectura, inserción y capacidad de crear tablas antes de iniciar una escritura. En modo embebido consultan los derechos efectivos del motor, incluidos los roles anidados y las concesiones de esquema. En modo TCP comprueban la propiedad del esquema, la cuenta administradora y las concesiones por tabla que pueden atribuir a la cuenta o a `PUBLIC`. La pérdida de un permiso requerido invalida la revisión previa. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--permisos-en-migraciones-programadas-de-h2)
- La aprobación H2 vincula el origen y el destino a la ruta que informa el motor y a la dirección de conexión en modo TCP o TLS. Los archivos homónimos en carpetas distintas requieren aprobaciones independientes. Las aprobaciones de H2 guardadas antes de incorporar la ruta requieren revisión. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--permisos-en-migraciones-programadas-de-h2)

## En desarrollo · Permisos en la copia interactiva de Oracle

- La copia de tablas relacionadas comprueba los permisos que necesita el plan al abrir la revisión y otra vez antes de escribir. Si crea tablas en otro esquema, comprueba la cuota del propietario y la capacidad de retirarlas cuando falle la copia. Si aprovecha tablas existentes, comprueba la lectura y la inserción de las columnas al copiar datos, y la alteración de la tabla hija cuando falte una relación. La copia de solo estructura evita exigir permiso de inserción. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--permisos-en-la-copia-interactiva-de-oracle)

## En desarrollo · Creación programada en un esquema ajeno de Oracle

- Antes de empezar, el programador comprueba los permisos para crear, cargar y retirar las tablas en caso de fallo. También comprueba los permisos de índices y relaciones cuando la receta los necesita. La cuota corresponde al propietario del destino y la revisión informa cuando la cuenta carece de acceso para consultarla. Los índices nuevos se crean en el esquema de destino. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--creación-programada-en-un-esquema-ajeno-de-oracle)

## En desarrollo · Relaciones a claves únicas en Oracle

- El catálogo detecta referencias a claves primarias o únicas y conserva tanto el orden de las columnas como el momento en que Oracle comprueba la restricción. La creación instala las restricciones únicas antes de las claves foráneas. La revisión identifica las relaciones existentes y pausa una tarea si se deshabilita una relación aprobada. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--relaciones-a-claves-únicas-en-oracle)

## En desarrollo · Revisión de identidad en migraciones programadas

- Las recetas programadas vinculan la aprobación al archivo, los perfiles, la estructura y la cuenta y roles efectivos de origen y destino. El programador comprueba de nuevo ese alcance justo antes de crear tablas, insertar filas faltantes o comenzar una transferencia por lotes.
- La comprobación de identidad tiene lugar antes de leer las definiciones. En PostgreSQL, revocar el acceso al esquema del destino dejó la receta en revisión.
- Si cambia el alcance, el programador conserva la pausa al reiniciar y exige volver a revisar. La aprobación anterior al cambio de formato también requiere una nueva revisión. La auditoría registra el destino, la huella de la receta y el resultado, sin incluir SQL, credenciales ni datos de filas. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--identidad-en-migraciones-programadas)
- En PostgreSQL, la revisión y la escritura comprueban `USAGE` sobre el esquema, `CREATE` para crear tablas y los permisos efectivos `SELECT` e `INSERT` de las columnas que intervienen. También admiten permisos concedidos por columna. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--permisos-directos-en-migraciones-programadas)
- En SQL Server, la revisión y la ejecución comprueban lectura por columna, inserción por tabla y `ALTER` cuando se copia un valor explícito en una columna `IDENTITY`. Para crear tablas, también comprueban `CREATE TABLE` y los permisos de `dbo` necesarios para el DDL, los datos y las claves foráneas. El origen se selecciona antes de iniciar la transacción de lectura. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--permisos-directos-en-migraciones-de-sql-server)
- En MySQL y MariaDB, la comparación y la reanudación verifican `SELECT` e `INSERT` de las columnas que usa la receta. En MariaDB se exige la visibilidad de la definición en el origen y en el destino por lotes, pues el catálogo puede ocultar las claves foráneas con permisos concedidos únicamente por columna. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--permisos-directos-en-migraciones-de-mysql-y-mariadb)
- La creación en MySQL y MariaDB comprueba los permisos de cada tabla e índice y los de las relaciones antes del primer DDL. Lee los roles activos y respeta las revocaciones parciales de MySQL. Si hay concesiones superpuestas cuya prioridad determina el permiso, la tarea solicita revisión. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--creación-programada-y-permisos-de-mysql-y-mariadb)
- En Oracle, el origen y el destino de una comparación o reanudación verifican la lectura con una consulta sin filas. El destino comprueba el permiso efectivo de inserción por tabla o columna. Al crear tablas se comprueba el permiso de creación y, en el esquema propio, la cuota predeterminada. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--permisos-en-migraciones-programadas-de-oracle)
- Las relaciones de Oracle interpretan un `UPDATE_RULE` nulo del controlador como `NO ACTION`. La huella de recetas aprobadas con el valor anterior cambia y pide una nueva revisión antes de escribir. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--permisos-en-migraciones-programadas-de-oracle)
- La copia relacionada prepara el DDL de tablas e índices antes de la primera escritura. En Oracle Free esto permitió conservar la instantánea de lectura y copiar un índice y una clave foránea con la cuenta limitada. El programador devuelve los errores inesperados del trabajador al solicitante y sigue atendiendo las tareas siguientes. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--permisos-en-migraciones-programadas-de-oracle)
- Las recetas de SQL Server cuya aprobación se obtuvo con un catálogo de conexión distinto del catálogo de origen requieren revisar de nuevo el contexto.
- **Ejecutar ahora**, **Editar** y el resultado `REVIEW_REQUIRED` de la CLI muestran el motivo de la pausa. El aviso distingue el bloqueo previo a escribir de una tarea cuyo resultado de escritura requiere revisión.

## En desarrollo · Tablas derivadas en CTE de escritura de SQL Server

- El editor completa columnas de escritura que descienden de subconsultas en `FROM` y CTE anteriores. Sigue las listas de alias por posición y resuelve nombres de esas proyecciones con la intercalación de la base.
- Una expresión calculada puede causar ambigüedad aunque carezca de un destino editable. Las fuentes de estructura desconocida conservan cobertura parcial. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--tablas-derivadas-en-cte-de-escritura-de-sql-server)

## En desarrollo · Resolución de columnas sin alias en CTE de SQL Server

- El editor usa el catálogo de SQL Server para comprobar si un nombre sin calificador pertenece a un único objeto en una CTE con varias fuentes físicas. Comprueba los permisos de escritura después de resolver el origen. La inspección señala los nombres ambiguos y mantiene la cobertura parcial cuando el catálogo de una fuente es inaccesible.
- Quedan los ámbitos de varias fuentes con proyecciones derivadas, expresiones más complejas y la verificación en las demás plataformas. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--resolución-de-columnas-sin-alias-en-cte-de-sql-server)

## En desarrollo · CTE de escritura con JOIN en SQL Server

- El autocompletado sigue las columnas calificadas hasta su tabla o alias en las CTE con `JOIN`. Consulta los permisos efectivos y conserva el destino de las columnas ya elegidas en `INSERT` o `UPDATE`.
- La inspección señala destinos de orígenes distintos. Se conservan como cobertura parcial las proyecciones que requieren resolver columnas sin calificador entre varias fuentes y las expresiones complejas. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--cte-de-escritura-con-join-en-sql-server)

## En desarrollo · CTE como destino en SQL Server

- El editor sigue las columnas de escritura de una CTE de tabla única hasta su origen. Conserva los nombres que ve el usuario al completar `INSERT` y `UPDATE`, incluso en proyecciones encadenadas y con una referencia de destino por alias.
- El catálogo comprueba el alcance de permisos que LocalDB exige para actualizar la CTE y conserva el tratamiento independiente de una inserción. Quedan las CTE con varias fuentes, las proyecciones complejas y la validación en otras ediciones. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--cte-como-destino-en-sql-server)

## En desarrollo · Escrituras con alias y CTE en el editor

- El autocompletado distingue los destinos del lado izquierdo de `SET` de las referencias que se leen en el lado derecho. SQL Server resuelve el alias de destino declarado en `FROM`. MySQL y MariaDB proponen columnas que el usuario puede actualizar en cada alias físico de un `JOIN`.
- La inspección reconoce las listas de inserción con CTE y comprueba la cantidad de valores en las asignaciones agrupadas de PostgreSQL. Las CTE como destino de una escritura, las formas ambiguas y las expresiones fuera del alcance conservan cobertura parcial. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--escrituras-con-alias-y-cte-en-el-editor)

## En desarrollo · Autocompletado e inspección de catálogo en MySQL y MariaDB

- El autocompletado comprueba los permisos efectivos de la pestaña para `SELECT`, listas directas de `INSERT` y asignaciones directas de `UPDATE`. Los roles activos y las tablas temporales de la sesión se reflejan en las sugerencias.
- La inspección confirma columnas ausentes cuando puede cotejar la lista visible con la definición de la tabla. Si los permisos o el formato de la definición limitan ese cotejo, el informe marca la cobertura parcial. Las proyecciones locales siguen disponibles con transacción manual. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--autocompletado-e-inspección-de-catálogo-en-mysql-y-mariadb)

## En desarrollo · Autocompletado e inspección de catálogo en SQL Server

- El autocompletado resuelve las tablas con el esquema y el usuario activos. Sugiere columnas de tablas temporales locales y de otras bases accesibles de la misma instancia. La selección con corchetes conserva nombres que contienen puntos u otros caracteres especiales.
- La lista directa de `INSERT` comprueba el permiso de la tabla. `SELECT` y las asignaciones directas de `UPDATE` comprueban permisos por columna. Si el catálogo está restringido o la identidad de la conexión auxiliar difiere, la inspección señala cobertura parcial. Las proyecciones locales siguen disponibles en modo de transacción manual. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--autocompletado-e-inspección-de-catálogo-en-sql-server)

## En desarrollo · Autocompletado de catálogo en PostgreSQL

- El autocompletado de columnas usa el orden efectivo de esquemas y el rol de la pestaña. Respeta las tablas temporales de esa sesión y los nombres calificados. Una consulta de catálogo agrupa hasta 64 fuentes de la consulta activa y vuelve a comprobar los permisos en cada solicitud.
- Las listas de `INSERT` y los destinos reconocidos de `UPDATE … SET` muestran columnas con permiso de escritura. Las expresiones usan los permisos de lectura. Las proyecciones locales siguen disponibles cuando el catálogo está ocupado o la pestaña está en modo de transacción manual. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--autocompletado-de-catálogo-en-postgresql)

## En desarrollo · Inspección de escrituras y contexto PostgreSQL

- **Inspeccionar SQL** señala listas explícitas de `INSERT` con distinta cantidad de columnas y valores, y destinos repetidos en las formas y dialectos que los rechazan. El informe permite saltar al punto detectado. La inspección de las sentencias de escritura conserva el indicador de cobertura parcial.
- En PostgreSQL, el inspector usa el orden de esquemas de la sesión de consulta y comprueba los permisos por columna para `SELECT`, `INSERT` y `UPDATE`. Las tablas temporales, un rol auxiliar distinto y las transacciones manuales conservan solo las comprobaciones locales donde el catálogo queda sin verificar. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--inspección-de-escrituras-y-contexto-postgresql)

## En desarrollo · Despliegue del renombrado de funciones en SQL Server

- **Proyecto SQL → Símbolos SQL → Renombrar** ofrece un ZIP con `01-install.sql` y `02-retire.sql` para funciones compatibles de SQL Server. El primer paso crea la función con el nombre nuevo y conserva los permisos directos. Tras migrar los consumidores, el segundo comprueba la definición, los permisos y las dependencias visibles antes de retirar la anterior. **Aplicar** en la vista previa guarda los archivos del proyecto.
- La revisión protege ambos pasos ante cambios de usuario, destino, definición o permisos. El despliegue exige control de la base para comprobar el catálogo y reproducir los permisos. Los módulos firmados, con propietario explícito, ejecución delegada, propiedades extendidas, compilación nativa o permisos por columna conservan el renombrado de archivos. Los accesos externos y el SQL construido en tiempo de ejecución requieren revisión antes del retiro.
- El despliegue en LocalDB se verificó con funciones escalares y funciones tabulares en línea y de varias sentencias. En Oracle, la revisión de proyectos detecta referencias opacas en `EXECUTE IMMEDIATE`, `OPEN … FOR` y `DBMS_SQL.PARSE`. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--despliegue-del-renombrado-de-funciones)

## En desarrollo · Renombrado de funciones SQL Server y SQL dinámico

- En **Proyecto SQL → Símbolos SQL**, el renombrado de una función de SQL Server con esquema revisa su identidad y definición en el catálogo. La vista previa lista los cambios en los archivos. Antes de guardar verifica de nuevo la función, el usuario y la base. El alcance de la entrega es la edición del proyecto.
- El análisis de SQL dinámico de SQL Server distingue lotes escalares independientes de llamadas con referencias, variables o ejecución remota. PostgreSQL analiza `pg_catalog.format` con sustituciones literales `%I` y `%L` y solicita revisión para nombres que se construyen en tiempo de ejecución. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--renombrado-de-funciones-sql-server-y-sql-dinámico)

## En desarrollo · Refactorización PostgreSQL y XML de SQL Server

- **Proyecto SQL → Símbolos SQL** distingue las sobrecargas de PostgreSQL con argumentos `CASE`, `COALESCE` y arreglos construidos a partir de columnas calificadas. La vista previa conserva los cambios por archivo y el `ALTER FUNCTION` de la firma elegida. Aplicar vuelve a comprobar el catálogo antes de escribir en el proyecto.
- La ayuda de firmas de SQL Server distingue el XML sin esquema de `xml(DOCUMENT …)` y `xml(CONTENT …)`. Para XML tipado comprueba la base, el esquema y la colección, incluso si el argumento proviene de otra función. Si falta la identidad o la columna es inaccesible, mantiene la firma sin confirmar. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--refactorización-postgresql-y-xml-de-sql-server)

## En desarrollo · Firmas de PostgreSQL con expresiones condicionales

- La ayuda de firmas del editor usa el tipo de `CASE` y `COALESCE` para resolver sobrecargas. Compara los tipos de las ramas mediante el catálogo, incluidos dominios, arreglos y conversiones numéricas. Conserva las opciones sin elegir una firma si algún tipo es inaccesible o la conversión requiere más información.
- PostgreSQL 16.9 confirmó los tipos con `pg_typeof` y el laboratorio abrió la ventana de firmas con el JAR local. La validación empleó un servidor desechable y datos sintéticos. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--firmas-de-postgresql-con-expresiones-condicionales)

## En desarrollo · Autocompletado inicial y preparación de paquetes

- Las solicitudes de autocompletado que coinciden con la carga inicial del esquema se retoman cuando se dispone del contexto JDBC. Se conserva el texto, el cursor y el editor que originaron la solicitud. Escape cancela una solicitud diferida.
- La preparación de escritorio verifica el estado del APK conservado antes de mover binarios. Los directorios de preparación que contienen solo paquetes de escritorio pueden completar el flujo. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--autocompletado-inicial-y-entrega)

## 0.19.214 · Edición revisada de Redis

- La edición usa la clave exacta, la identidad ACL y la base lógica de la revisión. Vuelve a leer el valor y el vencimiento antes de escribir. Redis descarta el cambio si detecta una escritura concurrente y conserva el vencimiento original al guardar. [Pruebas](docs/TEST_MATRIX.md#019214--edición-revisada-de-redis)

- Los paquetes de Windows, Linux y macOS están preparados en `dist` con sus nombres fijos. Se comprobó la actualización de Windows y el arranque en ambos Debian. Los dos ZIP de macOS pasaron las comprobaciones de arquitectura e integridad. [Candidato de escritorio](docs/TEST_MATRIX.md#019214--candidato-de-escritorio)

## 0.19.213 · Explorador NoSQL y estabilidad del editor

- Los exploradores cancelan lecturas al pulsar **Cancelar** o cerrar la pestaña. En Redis el socket queda disponible para su cierre antes de autenticar. En MongoDB se interrumpe la lectura y se permite al monitor del controlador terminar el saludo pendiente antes de liberar los JAR. [Pruebas](docs/TEST_MATRIX.md#019213--cancelación-en-el-explorador-nosql)
- La 0.19.213 está publicada para Windows, Linux y macOS. Los seis paquetes públicos coinciden con el candidato verificado. El ensayo de actualización de Windows parte de la versión 0.19.212. macOS pasó las pruebas gráficas en Intel y Apple Silicon. [Auditoría de publicación](docs/evidence/0.19.213-stable.json) · [Pruebas](docs/TEST_MATRIX.md#019213--paquetes-de-escritorio)

## En desarrollo · Evidencia de los paquetes publicados

- La revisión local de CI exige pruebas gráficas con el JAR de cada paquete y vincula los cinco recibos con el commit y el manifiesto antes de publicar. El informe consolidado acompaña a los paquetes del canal. Queda comprobar este flujo en una publicación alojada posterior. [Pruebas](docs/TEST_MATRIX.md#019213--publicación-estable-y-evidencia-por-plataforma)

## En desarrollo · Autocompletado al cambiar el documento

- El autocompletado valida el cursor y usa una sola lectura del documento para analizar e insertar sugerencias. Si el cursor queda fuera del texto durante una actualización, descarta la sugerencia. La 0.19.213 pasó el recorrido del editor en macOS Intel y Apple Silicon. [Pruebas](docs/TEST_MATRIX.md#019213--navegación-a-incidencias-en-escritorio)

## En desarrollo · Explorador nativo de MongoDB y Redis

- MongoDB permite revisar y reemplazar un documento por su `_id` con JSON extendido. El guardado está vinculado al destino revisado y comprueba el documento antes de escribir. El constructor organiza las etapas de una agregación de lectura y usa el mismo límite de resultados de la consulta MQL.
- Redis permite navegar por patrón y cursor, abrir una clave exacta y ver muestras de cadenas, hashes, listas, conjuntos, conjuntos ordenados y streams. La interfaz informa permisos denegados y distingue una clave inexistente de una lectura rechazada. [Guía](README.md#primeros-pasos)
- Ambos exploradores admiten una CA privada por pestaña y conservan la validación del nombre del servidor. Cambiar la autoridad seleccionada en MongoDB vuelve obsoleta una revisión de documento pendiente. [Guía](README.md#primeros-pasos)

## 0.19.212 · Paquetes listos para publicación

- `dist` contiene los paquetes de escritorio para Windows x64, Linux x64 y ARM64, y macOS Intel y Apple Silicon. Los nombres fijos y los manifiestos conservan la compatibilidad con el canal estable. Se verificó localmente la actualización desde 0.19.211 en Windows. [Pruebas de paquetes](docs/TEST_MATRIX.md#019212--paquetes-de-escritorio) · [Manifiesto](dist/update-manifest.json)

## 0.19.211 · Ensayo alojado en staging

- El ensayo publicado pasó en GitHub Actions con PostgreSQL 16.16, TLS y permisos restringidos. Se confirmaron seis recibos, el registro del ambiente y la repetición con cero migraciones. El verificador local añadió un cotejo exportable por commit, JAR, revisión, aprobación y auditoría. Queda repetir la promoción real `apply` contra un destino desechable separado del runner. [Pruebas](docs/TEST_MATRIX.md#019211--ensayo-alojado-en-staging)

## En desarrollo sobre 0.19.211 · Revisión y ensayo de promoción con TLS

- El workflow ofrece revisión del destino, aplicación y ensayo desechable. La revisión conserva la huella para el paso de aplicación. El ejecutor puede preparar un almacén temporal con el PEM del ambiente para los controladores de SQL Server y MySQL. [Guía](README.md#promover-migraciones-aprobadas)

## En desarrollo sobre 0.19.211 · Recibo de promoción en CI

- El flujo de GitHub coteja el commit solicitado con el checkout y ejecuta el compilado mediante el mismo comando de promoción usado en la prueba local. Conserva un recibo con el JAR, el destino revisado, las aprobaciones y la huella que identifica la fila de auditoría. La promoción queda sin confirmar en CI si falta el recibo o la auditoría correspondiente. [Guía](README.md#promover-migraciones-aprobadas)

## En desarrollo sobre 0.19.211 · Validación de objetos programables

- La huella del ensayo y la revisión de destino incluyen las rutinas, los disparadores y los eventos que expone cada motor. Cambiar el cuerpo conservando el nombre y la firma, reasignar la función de un disparador PostgreSQL o deshabilitar un disparador invalida la revisión en los laboratorios que cubren cada caso. La revisión falla si el catálogo conoce el objeto y oculta una definición necesaria. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--validación-de-objetos-programables)

## En desarrollo sobre 0.19.211 · Revisión del destino antes del despliegue

- El escritorio y la CLI requieren una revisión vigente del destino para desplegar un artefacto protegido. Se valida el esquema visible, la identidad de la conexión, el ambiente y las versiones pendientes antes de ejecutar una sentencia o crear el historial. El flujo manual de GitHub usa la huella obtenida con `migration review-target`. [Guía](README.md#promover-migraciones-aprobadas)

## 0.19.211 · Aceptación del destino de una migración

- Siete motores pasaron la comprobación de rollback tras cambiar una columna, la composición de un índice, la dependencia de una vista o el destino de una clave foránea. En los siete se reprodujo una promoción con DDL e historial después de modificar el esquema de destino. La comprobación pendiente debe ejecutarse antes de escribir la migración o su historial. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--cambios-en-el-destino-de-una-migración-aprobada)

## En desarrollo sobre 0.19.211 · Verificación del rollback

- El laboratorio incluye en la huella estructural las claves primarias y foráneas, los índices que expone JDBC y las definiciones de vistas. Al terminar `down.sql`, el resultado requiere recuperar la huella anterior para que se pueda aprobar.
- El ensayo dejó por separado una columna, un índice o una vista que apuntaba a otra tabla con las mismas columnas. En cada caso el laboratorio rechazó la aprobación hasta ensayar un rollback que restaurara la estructura. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--verificación-del-rollback)

## En desarrollo sobre 0.19.211 · Cobertura de la inspección SQL

- El informe muestra **Cobertura parcial** si quedan columnas sin verificar en el catálogo, se alcanza un límite de análisis o hay sentencias fuera del alcance de la inspección. Las incidencias con ubicación confirmada permanecen disponibles para navegar. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--cobertura-de-la-inspección-sql)

## En desarrollo sobre 0.19.211 · Inspecciones simultáneas

- Cada consulta puede inspeccionar su SQL en segundo plano. Volver a inspeccionar o cerrar una pestaña cancela la tarea de esa consulta. Un error de análisis, como una comilla abierta, aparece en el informe de su propia pestaña y permite volver a intentar sin interrumpir la edición. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--inspecciones-simultáneas)

## En desarrollo sobre 0.19.211 · Inspección SQL en la consulta

- **Inspeccionar SQL** abre un informe en los resultados de la pestaña que inició el análisis. Se puede ordenar por línea, columna o identificador y pulsar **Intro** o hacer doble clic para seleccionar el texto exacto mientras el editor sigue disponible.
- Si cambia el texto o el contexto de conexión, el informe desactiva el salto y permite volver a analizar la consulta completa. Los errores de ejecución con una ubicación imprecisa ofrecen ir a la sentencia vinculada. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--navegación-a-incidencias-sql)

## 0.19.211 · Paquetes de escritorio y Android 0.18.34

- Windows x64, Linux x64/ARM64 y macOS Intel/Apple Silicon llevan las mejoras del catálogo, la exportación por lotes y la recuperación de transferencias. Los manifiestos conservan los nombres fijos del canal estable.
- Android comparte la optimización del catálogo y añade la vista paginada de SQL, el acceso al asistente de restauración MySQL/MariaDB y la vista de solo lectura de resultados visibles. Su versión de actualización es **0.18.34**. [Guía móvil](android/README.md#01834--archivos-sql-y-resultados)

## En desarrollo · Lectura del catálogo a escala

- La capa de conexión analiza el SQL de las sentencias directas y preparadas con patrones precalculados. Las lecturas de resultados y metadatos omiten ese análisis. Se mantienen el control de transacciones explícitas, los puntos de guardado y el seguimiento de los cambios de base y esquema.
- El escenario de rendimiento verifica catálogos de hasta 5.000 tablas y una copia reanudable de 10.002 filas en PostgreSQL, MySQL y MariaDB. La comparación con el JAR anterior y las repeticiones dirigidas cierran el criterio de línea base reproducible. [Protocolo y resultados](docs/PERFORMANCE_BENCHMARKS.md#línea-base-de-catálogo-y-transferencia)

## En desarrollo · Transferencias por lotes con latencia

- La copia con registro de avance usa inserciones parametrizadas de varias filas en MySQL y MariaDB cuando el tamaño del lote cabe en los límites del servidor. Conserva el envío JDBC anterior para columnas de tamaño incierto, lotes grandes o un límite de paquete indicado en la URL. Verifica cuántas filas aceptó el motor antes de confirmar y mantiene el registro de avance.
- Los laboratorios combinan catálogo, consultas, un bloqueo real, cancelación y pérdida del acuse de un `COMMIT`. El reintento reconcilia las claves con el destino y conserva las escrituras de otras sesiones. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--transferencias-por-lotes-con-latencia)

## En desarrollo · Cancelación de transferencias bloqueadas

- **Cancelar migración** interrumpe la sentencia JDBC activa en segundo plano durante la comparación y la copia de filas relacionadas. En la copia por lotes se revierten las operaciones pendientes y se conserva el avance confirmado en el diario.
- Las transferencias rechazan un destino con una transacción abierta mediante SQL `BEGIN`, igual que uno con auto-commit desactivado. La copia por lotes conserva la transacción que ya exista en el origen. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--cancelación-de-transferencias-bloqueadas)

## En desarrollo · Paginación y exportación de resultados grandes

- La exportación de PostgreSQL usa un cursor por lotes. AdisDB cierra la transacción que abre para exportar y respeta una transacción abierta por el usuario. Connector/J lee el resultado en flujo sin requerir un cursor configurado en la URL.
- Los siete motores con paginación nativa de AdisDB verificaron páginas de 251 filas, navegación avanzada, inserción desde otra sesión y exportación de 100.003 filas con un máximo de 96 MiB de heap. La cancelación conservó el archivo anterior y permitió reutilizar la conexión de lectura. [Matriz de pruebas](docs/TEST_MATRIX.md#en-desarrollo--paginación-y-exportación-de-resultados-grandes)

## En desarrollo · Historial de migraciones en SQL Server

- El historial usa `DATETIME2(3)` para la fecha de instalación y resuelve la tabla según el esquema efectivo del usuario. SQL Server puede crear el historial al preparar una base nueva aunque otro esquema contenga una tabla con el mismo nombre. LocalDB verificó la aprobación en otra base desechable, la aplicación con un usuario limitado, la repetición sin duplicar cambios y la reversión al fallar una aserción. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--historial-de-migraciones-en-sql-server)

## En desarrollo · Renombrado validado con columnas PostgreSQL

- **Proyecto SQL → Símbolos SQL** distingue funciones sobrecargadas al recibir una columna de una tabla calificada con su esquema. La vista previa usa el tipo real que puede leer el usuario. Si cambia el tipo, la firma o la definición, el proyecto exige una nueva revisión antes de modificar los archivos.
- El índice señala el archivo y la línea cuando un bloque PL/pgSQL o `DO` ejecuta SQL calculado o contiene una referencia dinámica al símbolo. Una consulta dinámica literal sin relación con el símbolo permite continuar. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--renombrado-validado-con-columnas-postgresql)
- El programador espera a liberar el bloqueo del archivo de tareas antes de informar que está inactivo. La regresión cubre dos ejecutores sobre una planificación temporal y la revalidación del estado persistido entre ambos. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--renombrado-validado-con-columnas-postgresql)

## 0.19.210 · Guardado y ventana de resultados

- El guardado de ediciones bloquea nuevas escrituras sin retirar la fila vacía de inserción. Así la cuadrícula conserva la posición de la fila editada, la selección y el desplazamiento durante el guardado manual y automático.
- **En ventana** abre una copia de solo lectura de las filas visibles, con el filtro y el orden de filas y columnas aplicados al abrir. El editor de consultas permanece disponible. [Matriz de pruebas](docs/TEST_MATRIX.md#019210--guardado-y-ventana-de-resultados)

## 0.19.209 · Apertura y restauración de archivos SQL grandes

- **Abrir archivo SQL** y arrastrar un `.sql` al área de trabajo abren los archivos mayores de 16 MiB en una pestaña de solo lectura. Se puede avanzar, retroceder o saltar a cualquier página. Los bloques se leen en segundo plano y conservan los caracteres UTF-8 y UTF-16 con BOM aunque crucen el límite de una página.
- **Importar / restaurar SQL…** lleva el archivo de la pestaña al asistente. Después de elegir el destino, el usuario revisa el archivo y confirma la escritura. La ejecución usa una copia temporal en disco de los bytes revisados. El analizador limita el tamaño de cada sentencia. Se validó un respaldo generado por AdisDB de 35.410.066 bytes en MariaDB con permisos limitados. [Matriz de pruebas](docs/TEST_MATRIX.md#019209--archivos-sql-grandes)

## 0.19.208 · Propuestas de IA y paquetes

- En la generación de SQL, el asistente indica la sintaxis de límite del motor, pide la información faltante y explica las denegaciones. Vicky aprobó los 42 casos sintéticos en siete dialectos. El perfil de solo lectura bloquea borradores de escritura o cambios de sesión antes de cargarlos. [Resultados de IA](docs/AI_SQL_QUALITY.md#019208)
- Los paquetes de escritorio de Windows, Linux x64 y ARM64, macOS Intel y Apple Silicon y los manifiestos están preparados en las rutas fijas del repositorio. [Pruebas](docs/TEST_MATRIX.md#019208--calidad-de-ia-y-distribución-de-escritorio) · [Manifiesto](dist/update-manifest.json)

## En desarrollo · Aceptación de entornos

- La transición macOS de 0.19.206 a 0.19.207 se verificó con los dos paquetes completos y relanzamiento simulado. La matriz nativa de GitHub aprobó desde la rama de prueba. [Ejecución](https://github.com/alexo8ec/IDE_Bases/actions/runs/48302064265)
- La promoción por TLS acepta un PEM explícito en MariaDB. Los laboratorios de PostgreSQL, MySQL y MariaDB comprobaron cuentas limitadas, aprobaciones y repetición idempotente. La evaluación de IA incorporó ensayos con Vicky y un proveedor compatible con modelo local. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--aceptación-de-entornos)

## En desarrollo · Catálogo PostgreSQL por MCP

- El modo `catalog-review` usa un perfil JSON explícito, TLS con verificación de nombre y una lista de esquemas. Devuelve los nombres de relaciones y columnas legibles en una instantánea de solo lectura.
- PostgreSQL pasó las pruebas con dos clientes MCP y roles de laboratorio. El criterio MCP local pasa a 2/2 y la madurez global a 7,50/10 en el candidato. Los paquetes de `dist` corresponden a la entrega anterior de 0.19.207. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--catálogo-postgresql-por-mcp)

## 0.19.207 · Firmas de SQL Server y refactorización de PostgreSQL

- La lectura de tipos de SQL Server conserva la base, el esquema y el nombre del tipo de alias para columnas y retornos de funciones. La prueba de LocalDB distinguió tipos entre bases y dejó sin resolver las referencias ambiguas o privadas.
- Proyecto SQL incorpora la navegación por firma y la vista previa de renombrado de PostgreSQL. Oracle incorpora la resolución de tipos de colección de esquema. [Pruebas](docs/TEST_MATRIX.md#019207--firmas-sql-y-distribución)
- Los seis paquetes de escritorio ocupan los nombres fijos rastreados en `dist`. Windows portable y Debian x64 y ARM64 aprobaron la transición desde 0.19.206. GitHub Actions comprobó el arranque y las ventanas de la 0.19.207 usando los ZIP nativos de macOS Intel y Apple Silicon, con zoom inicial de 80 %. [Manifiesto](dist/update-manifest.json) · [Ejecución de publicación](https://github.com/alexo8ec/IDE_Bases/actions/runs/48288424603)

## En desarrollo · Renombrado por firma y colecciones de Oracle

- En Proyecto SQL, F12, Buscar usos y F2 distinguen las funciones PostgreSQL sobrecargadas mediante su identidad en el catálogo. La vista previa muestra los archivos afectados y el `ALTER FUNCTION` con sus tipos de entrada. Aplicar vuelve a comprobar el catálogo y los archivos, y guarda los cambios del proyecto.
- La ayuda de firmas de Oracle conserva el propietario y el nombre de los tipos SQL al resolver conversiones explícitas y resultados de funciones anidadas. Los nombres entrecomillados conservan sus mayúsculas y minúsculas.
- Este candidato conserva la versión de escritorio 0.19.206. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--renombrado-por-firma-y-colecciones-de-oracle)

## 0.19.206 · Tipos compuestos de PostgreSQL en el editor

- La ayuda de firmas usa los identificadores de tipo del catálogo para campos anidados, dominios y nombres entrecomillados. Reconoce campos de resultados de funciones y distingue el tipo de un elemento del de un corte cuando el arreglo está envuelto en un dominio.
- El laboratorio PostgreSQL 16.9 por TLS contrastó las sobrecargas con el servidor bajo un rol con SELECT por columna. La inferencia queda abierta para campos inaccesibles, eliminados o de tipo desconocido. [Pruebas](docs/TEST_MATRIX.md#019206--tipos-compuestos-de-postgresql)
- El actualizador identificó y verificó los cinco paquetes de escritorio por plataforma. Windows portable y Debian x64 pasaron la transición desde 0.19.205. El candidato tiene comprobación de empaquetado para macOS Intel y Apple Silicon. Quedan pendientes sus ensayos gráficos en estos binarios y la firma pública. [Manifiesto](dist/update-manifest.json) · [Informe](dist/publication-report.json)

## 0.19.205 · Recuperación de transferencias por lotes

- El escenario nativo de 50.002 filas interrumpe al escritor en el quinto lote, después de escribir y antes de registrar el COMMIT, antes de confirmar, después de confirmar o al perder el acuse por TCP. Verifica el mismo diario, las 25.001 relaciones compuestas, las restricciones activas, una fila concurrente y una repetición sin inserciones. Registra tiempos, consultas por clave y picos de memoria por área del heap. [Matriz de pruebas](docs/TEST_MATRIX.md#019205--recuperación-de-50002-filas)
- MySQL y MariaDB aprovechan las búsquedas agrupadas para claves y columnas de ancho acotado. Cada lote conserva su transacción y la verificación final vuelve a comparar las filas. [Implementación](src/com/nexodb/db/RelatedRowTransfer.java)
- El editor de PostgreSQL consulta el catálogo para distinguir el elemento, el corte y el dominio de un arreglo. El laboratorio comparó las firmas del editor con las que eligió PostgreSQL 16.9 para las mismas expresiones. [Pruebas de firmas](build/release-019205/postgresql-signatures.log)
- El instalador y el portable Windows x64, los DEB Linux x64 y ARM64 y los ZIP macOS Intel y Apple Silicon están preparados con nombre fijo y manifiesto estable. La firma pública queda aplazada. [Manifiesto](dist/update-manifest.json) · [Informe](dist/publication-report.json)

## 0.19.204 · Ventana de trabajo en macOS

- La ventana guardada se ajusta al monitor donde ocupa más espacio, incluso si sus coordenadas son negativas. Si el monitor ya no está disponible, el IDE mueve la ventana al área útil del principal.
- Intel y Apple Silicon pasaron el recorrido gráfico con el Java y el JAR de los ZIP de la 0.19.204. El IDE restauró un espacio de trabajo guardado fuera de pantalla al 80 %, y el diálogo de confirmación y la pestaña Revisión SQL se mantuvieron accesibles al 200 %. [Matriz de pruebas](docs/TEST_MATRIX.md#019204--ventana-y-paquetes-de-escritorio)
- Los seis paquetes de escritorio 0.19.204 y sus manifiestos ocupan los nombres fijos de `dist`. Windows portable y Debian x64 verificaron el reemplazo desde la 0.19.203. Los cinco destinos del actualizador aprobaron la comprobación de integridad de los paquetes. Esta entrega deja aplazadas la firma pública y la notarización. [Manifiesto](dist/update-manifest.json) · [Informe](dist/publication-report.json)

## 0.19.203 · Editor SQL y actualización de escritorio

- El `ORDER BY` global de `UNION`, `INTERSECT` y `EXCEPT` sugiere las columnas de salida del primer SELECT en PostgreSQL, SQL Server, MySQL y MariaDB. Las inspecciones señalan nombres ausentes o repetidos cuando la proyección es conocida. El recorrido nativo de PostgreSQL verificó la misma regla en el servidor.
- El divisor del asistente calcula el espacio del editor a partir del contenido visible de las pestañas. Conserva sitio para el SQL al usar escalado alto.
- La verificación de publicación exige que el manifiesto del actualizador, el inventario de entrega, las sumas por archivo y `SHA256SUMS.txt` coincidan. El informe también registra la huella del JAR del portable. [Pruebas](docs/TEST_MATRIX.md#019203--editor-sql-y-actualización-de-escritorio)
- El instalador y el ZIP de Windows x64, los DEB de Linux x64 y ARM64 y los ZIP de macOS Intel y Apple Silicon se prepararon con el manifiesto estable de la versión. [Pruebas de 0.19.203](docs/TEST_MATRIX.md#019203--editor-sql-y-actualización-de-escritorio)
- Se comprobó el reemplazo del portable de Windows y la instalación de los DEB sobre la 0.19.202. Linux x64 y Windows pasaron la prueba gráfica de IA al 200 %. En macOS queda pendiente instalar y actualizar el candidato en ambos procesadores. [Matriz de pruebas](docs/TEST_MATRIX.md#019203--editor-sql-y-actualización-de-escritorio)

## En desarrollo · Argumentos SQL y recuperación con 50.002 filas

- El inspector comprueba columnas simples dentro de funciones como `COALESCE`, `COUNT(DISTINCT ...)` y `SUM`, además de variantes como `LEN`, `NVL` e `IFNULL`. Resuelve el ámbito visible, el catálogo y las columnas unificadas con `USING`. Las regresiones cubren conversiones, parámetros y metadatos incompletos.
- H2 y SQLite recuperaron 50.002 filas de origen al terminar el escritor antes y después del quinto commit. PostgreSQL pasó el corte de la respuesta de ese commit con una escritura concurrente. Los tres motores verificaron 25.001 relaciones compuestas y una repetición sin inserciones. [Evidencia](docs/TEST_MATRIX.md#en-desarrollo--argumentos-sql-y-recuperación-con-50002-filas)
- MySQL 8.4.13 diferenció una denegación antes de aplicar SQL de un fallo de verificación posterior a sentencias confirmadas. En el segundo caso la CLI avisa que pueden quedar cambios aplicados, conserva el código SQLSTATE y registra `RESULTADO_PARCIAL` sin guardar el SQL ni la clave. Se verificaron el rechazo de un certificado TLS sin confianza y el historial que bloquea un reintento automático. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--argumentos-sql-y-recuperación-con-50002-filas)
- La evaluación real de Vicky en SQL Server obtuvo tres coincidencias con la referencia y tres casos para revisión humana. [Registro](build/qa-excellence-sql-expressions/vicky-sqlserver-quality.log)

## En desarrollo · Calidad de IA y recuperación tras un corte

- El asistente conserva la explicación y muestra un diagnóstico cuando OpenAI o una API compatible informa una respuesta incompleta, o cuando el texto contiene varios bloques SQL o un bloque sin cerrar. La pestaña de SQL propuesto queda vacía. La revisión identifica operaciones sensibles adicionales que se presentan como `SELECT`, incluidos bloqueos, acceso a archivos y llamadas con efectos de sesión.
- El conjunto de evaluación incluye seis casos para cada uno de siete dialectos. Las consultas de referencia se ejecutaron exclusivamente en H2 y SQLite en memoria. El ejecutor puede medir un proveedor configurado con solicitudes sintéticas. [Procedimiento](docs/AI_SQL_QUALITY.md)
- SQL Server 2022 CU15 Developer y Oracle Free 23.26.4 aprobaron el corte TCP al confirmar. Se conservaron 250 filas ya confirmadas, se recuperaron 352 y se verificaron 301 relaciones compuestas. El reintento conservó y reportó la fila de otra sesión. Repetir insertó cero filas. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--calidad-de-ia-y-recuperación-tras-un-corte)
- H2 y SQLite verificaron la recuperación después de terminar el proceso justo tras el mismo commit en archivos temporales. Vicky completó un primer ensayo real de PostgreSQL con tres coincidencias y tres respuestas pendientes de revisión humana. [Matriz de pruebas](docs/TEST_MATRIX.md#en-desarrollo--calidad-de-ia-y-recuperación-tras-un-corte)

## En desarrollo · Firma de actualizaciones y limpieza de mensajes

- El firmante Ed25519 genera una prueba para los bytes del manifiesto final, el canal canónico, una secuencia y una vigencia. El laboratorio verificó la aceptación del manifiesto 0.19.202 y el rechazo de una modificación. La opción de publicar con Authenticode obligatorio comprueba el certificado antes de compilar y exige un sello de tiempo también en los dos ejecutables distribuidos. Quedan pendientes instalar la identidad pública de Windows, disponer de Developer ID en macOS y aprovisionar la clave de confianza para el canal público. [Firma](docs/signing.md) · [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--firma-y-mensajes)
- **Mensajes** ofrece **Copiar selección**, **Seleccionar todo** y **Limpiar mensajes** mediante clic derecho. La limpieza se limita a la pestaña activa y permite que esa pestaña siga recibiendo la salida de una operación en curso.

## En desarrollo · Firmas SQL, red y macOS

- PostgreSQL resuelve sobrecargas con arreglos homogéneos y conversiones como `numeric(12, 2)`. Los arreglos de dominios conservan su identidad nativa. Un arreglo vacío sin tipo, uno mixto o uno incompleto mantiene las opciones sin escoger una sobrecarga.
- Los laboratorios de PostgreSQL, MySQL y MariaDB retrasan los bloques TCP y descartan la respuesta de `COMMIT`. El destino conserva el lote confirmado, el diario mantiene el estado pendiente y la reanudación conserva una fila insertada por otra sesión. [Pruebas y comandos](docs/TEST_MATRIX.md#en-desarrollo--firmas-sql-red-y-macos)
- El canal público 0.19.202 arrancó en macOS Intel y Apple Silicon en modo CLI. Ambas arquitecturas detectaron el mismo recorte en la prueba gráfica de IA al 200 %. Se ajustó el divisor de esa pantalla y se prepararon ZIP de prueba. El flujo de verificación de macOS ahora prueba las ventanas con el JAR y Java incluidos en el paquete. Falta ejecutar el candidato corregido en macOS. [Evidencia](docs/TEST_MATRIX.md#en-desarrollo--firmas-sql-red-y-macos)

## En desarrollo · Navegación al catálogo desde SQL

- **F12** busca primero la definición en los archivos del proyecto. Cuando encuentra una referencia a una tabla o vista sin definición local, intenta resolver el objeto en el catálogo de la conexión activa y abre su estructura. La búsqueda usa una sesión auxiliar de solo lectura. Si cambia la conexión durante la búsqueda, pide repetirla.
- Abrir la estructura carga metadatos. El IDE consulta las filas al seleccionar **Datos**. Se verificaron nombres y vistas en H2 y SQLite. PostgreSQL comprobó el acceso desde un rol limitado a los objetos autorizados. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--navegación-al-catálogo)
- Las transferencias con mapeo automático prefieren el nombre exacto. Cuando la única coincidencia difiere por mayúsculas, usan el nombre real del catálogo de destino. Si hay varias coincidencias, se exige elegir el nombre exacto. Las asignaciones guardadas conservan la revisión explícita.
- Los laboratorios PostgreSQL 16.9 y MariaDB 12.3.3 y 10.4.32 verificaron la recuperación de una transferencia al cerrar el proceso después del commit, con un escritor limitado a las tablas sintéticas. En cada versión se conservaron 250 filas confirmadas, se reanudaron 352, se verificaron 301 relaciones y se repitió la transferencia con cero inserciones. [Prueba nativa](docs/TEST_MATRIX.md#en-desarrollo--navegación-al-catálogo)

## 0.19.202 · Primeros pasos y revisión de migraciones

- La pantalla inicial ofrece una demostración SQLite temporal, conexión guiada a MySQL y PostgreSQL e importación de perfiles básicos de DBeaver y pgAdmin.
- El ensayo exporta un informe Markdown a partir de los mismos scripts SQL que se ejecutaron. La aprobación verifica que el artefacto original conserve la huella ensayada. [Instrucciones](README.md#primeros-pasos)
- El instalador y ZIP para Windows x64, los dos DEB de Linux y los dos ZIP de macOS se actualizaron en las rutas rastreadas de `dist`. El manifiesto estable local incluye las novedades y los SHA-256 de la 0.19.202. [Manifiesto](dist/update-manifest.json) · [Pruebas](docs/TEST_MATRIX.md#019202--primeros-pasos) · [Comparación](docs/PROFESSIONAL_PARITY_MATRIX.md#019202--primera-conexión-y-revisión-en-equipo)

## 0.19.201 · Mantenimiento de tablas

- El borrado y vaciado por lotes avanzan hasta completar las tablas aprobadas, salvo que el usuario cancele o falle una sentencia. El temporizador general sigue aplicándose a la revisión. La ejecución conserva el límite JDBC por sentencia y registra los cambios confirmados en **Mensajes**.
- Si el servidor pierde la conexión o vence el límite de una sentencia con un resultado incierto, el IDE detiene el lote y pide verificar el catálogo antes de repetir. Una nueva revisión se genera a partir de las tablas que siguen presentes. [Novedades](CHANGELOG.md#019201--mantenimiento-de-tablas-sin-corte-del-lote)
- Los seis paquetes de escritorio se actualizaron en las rutas rastreadas de `dist`. El manifiesto estable incluye la versión 0.19.201, sus novedades y los SHA-256 de cada paquete. [Manifiesto](dist/update-manifest.json) · [Pruebas](docs/TEST_MATRIX.md#019201--lotes-de-mantenimiento-largos)

## 0.19.200 · Progreso del borrado

- **Mensajes** registra el nombre de cada tabla al enviar y completar el borrado o vaciado por lotes. Si el motor agrupa las tablas en una sentencia o requiere confirmar la transacción, muestra el grupo y el estado de la confirmación.
- Para `DROP DATABASE` en MySQL y MariaDB, el IDE muestra hasta 100 tablas y vistas visibles antes de enviar la sentencia. Mientras espera al servidor, actualiza el tiempo transcurrido. Al recibir la respuesta, informa el resultado del comando. [Novedades](CHANGELOG.md#019200--progreso-del-borrado-en-mensajes) · [Pruebas](docs/TEST_MATRIX.md#019200--progreso-del-borrado)
- El instalador y el ZIP de Windows x64, los DEB de Linux x64 y ARM64 y los ZIP de macOS Intel y Apple Silicon reemplazan los paquetes de escritorio en los archivos rastreados de `dist`. El canal estable queda preparado para publicar con las novedades y los SHA-256 de esta versión. [Manifiesto del actualizador](dist/update-manifest.json)

## 0.19.199 · Entrega de escritorio

- El instalador y ZIP x64 de Windows, los DEB de Linux x64 y ARM64 y los ZIP de macOS Intel y Apple Silicon están preparados en los archivos rastreados de `dist`. Los manifiestos conservan sus nombres fijos, versión y SHA-256 por plataforma.
- Esta compilación incluye mantenimiento de tablas en segundo plano, el control de trabajos existentes de Agent, administración de PostgreSQL y la vista previa de copia de tablas. El manifiesto local está listo para publicar. [Novedades](CHANGELOG.md#019199--mantenimiento-de-tablas-y-administración-por-motor) · [Manifiesto](dist/update-manifest.json) · [Pruebas](docs/TEST_MATRIX.md#019199--paquetes-de-escritorio)

## Candidato · Mantenimiento de tablas

- En MySQL y MariaDB, la revisión y la ejecución del mantenimiento usan conexiones auxiliares. Una lectura por base obtiene las relaciones entrantes y conserva la verificación de dependencias externas, el orden de borrado y la confirmación escrita.
- El mantenimiento de una base figura en **Operaciones en segundo plano**. El IDE muestra el avance. Si se cancela un borrado después de que el servidor ejecutó varias sentencias, se conservan los cambios confirmados y se informa el avance alcanzado. [Pruebas](docs/TEST_MATRIX.md#candidato--mantenimiento-de-tablas)

## 0.19.198 · Entrega de escritorio

- Los archivos rastreados de `dist` reúnen el instalador y ZIP de Windows x64, los DEB de Linux x64 y ARM64 y los ZIP de macOS Intel y Apple Silicon. El candidato empaqueta los cambios probados hasta 0.19.197 y conserva los nombres fijos del actualizador.
- El instalador y runtime Windows pasaron la comprobación local. Los paquetes Linux y macOS pasaron integridad, arquitectura, permisos y contenido. Se verificó el SHA-256 de cada archivo contra el manifiesto estable de la 0.19.198. [Evidencia de build](build/release-019198/packaging.log) · [Manifiesto](dist/update-manifest.json)
- El JAR distribuido aprobó la prueba nativa de Oracle Free con Data Pump y depuración PL/SQL. [Matriz de pruebas](docs/TEST_MATRIX.md#019198--candidato-del-actualizador)

## Candidato de administración y transferencia

- **Base de datos → Administración específica del motor** abre Agent en SQL Server y administración de roles, políticas por fila, publicaciones y mantenimiento en PostgreSQL. Las escrituras siguen una revisión explícita y se aplica el permiso del motor.
- **Comparación de datos** admite la escritura revisada de altas y actualizaciones en SQL Server con esquema, clave primaria y restricciones activas. Se verificó una tarea programada con permisos limitados.
- **Copiar tabla** muestra la definición convertida antes de aprobar la creación de la tabla en el destino. **Rendimiento de consultas** lee estadísticas normalizadas por base en MySQL y MariaDB. La edición de escritorio 0.19.199 empaqueta los cambios de este candidato. [Paridad](docs/PROFESSIONAL_PARITY_MATRIX.md#019198-y-candidato-de-administración) · [Pruebas](docs/TEST_MATRIX.md#candidato-de-administración-y-transferencia)

## 0.19.197 · Resultados cargados y transferencias recurrentes

- El menú de la cuadrícula compara dos páginas cargadas, incluso después de cerrar las conexiones. El comparador conserva el mapeo por clave, marca cobertura parcial y permite exportar el informe.
- La sincronización selectiva acepta tablas PostgreSQL con esquema explícito y tablas InnoDB. Comprueba la clave, la cuenta, el catálogo y las filas bloqueadas. El destino PostgreSQL admite altas y actualizaciones. El programador acota y reintenta la espera ante bloqueos transitorios.
- Las pruebas de transferencia cubren una receta programada de MySQL a PostgreSQL con claves foráneas, reanudación mediante un registro persistente y ejecución posterior automática. [Matriz de pruebas](docs/TEST_MATRIX.md) · [Guía de comparación](docs/DATA_COMPARE.md)

## 0.19.196 · Conversión entre motores y restauración programada

- La copia reconoce UUID, JSON, texto sin límite y enteros MySQL sin signo. Cuando el destino recibe los documentos JSON como texto, la transferencia lo informa. Se traducen los valores predeterminados literales de los tipos cubiertos.
- El programador comprueba que el manifiesto corresponda al motor de destino antes de escribir y aplica los respaldos portátiles con el importador correspondiente. PostgreSQL conserva el esquema del respaldo y agrupa las tablas relacionadas dentro de una transacción. SQL Server ordena el borrado de dependientes antes de sus padres en grafos sin ciclos.
- Quedan pendientes las transferencias recurrentes entre motores con reintentos tras un reinicio, la restauración repetida con ciclos de claves foráneas en SQL Server y la recuperación a un instante. [Matriz de pruebas](docs/TEST_MATRIX.md) · [Paridad profesional](docs/PROFESSIONAL_PARITY_MATRIX.md)

## 0.19.195 · Respaldo y restauración programados

- El programador comprueba el manifiesto cuando acompaña al archivo SQL aprobado. La restauración completada guarda un informe con el destino y el SHA-256 del respaldo. Desde la CLI, `task run` devuelve su ruta.
- MySQL 8.4.13 y MariaDB 10.4.32 y 12.3.3 verificaron los horarios, la retención y la recuperación con cuentas separadas de lectura y escritura. Los cinco recorridos frente a dbForge suman 10/10. [Pruebas](docs/TEST_MATRIX.md#019195--respaldo-y-restauración-programados) · [Paridad](docs/PROFESSIONAL_PARITY_MATRIX.md#019195--dbforge-studio-for-mysql)

## 0.19.194 · Comparación y sincronización por CLI

- `compare` conserva la comparación de solo lectura y añade vista previa, selección y aplicación aprobada de altas y actualizaciones en tablas MySQL y MariaDB. La aprobación vincula la receta, las conexiones y los valores revisados.
- El comando genera un HTML de la comparación y una bitácora JSONL con resultado y códigos de salida. Las dos rutas nativas comprobaron la selección, el rechazo por cambios concurrentes, los conteos y la privacidad del informe. [Uso de la CLI](docs/DATA_COMPARE.md#comparación-y-sincronización-desde-la-cli) · [Pruebas](docs/TEST_MATRIX.md#019194--comparación-y-sincronización-por-cli)

## 0.19.193 · Paquetes de escritorio

- El candidato reúne el cambio de base PostgreSQL y las herramientas de Oracle de la 0.19.192. El comparador usa pestañas para las fuentes, el mapeo y las diferencias. Al finalizar abre la pestaña de resultados y mantiene el informe a mano. macOS conserva el 80 % de zoom predeterminado.
- El manifiesto estable conserva los nombres fijos y selecciona el paquete por sistema y arquitectura. El instalador de Windows y el ZIP para actualizar se generan junto con los DEB de Linux y los ZIP de macOS. [Pruebas de distribución](docs/TEST_MATRIX.md#019193--paquetes-y-actualizador)

## 0.19.192 · PostgreSQL, Oracle y publicación de escritorio

- En PostgreSQL, el Explorador, el selector **Base** y un `USE` al comienzo del bloque van por la misma ruta de apertura. AdisDB conserva el túnel del perfil, verifica el destino antes de reemplazar la sesión, conserva el borrador SQL y vuelve a leer los objetos y sugerencias. Si la apertura falla, conserva la sesión y evita ejecutar las sentencias siguientes. La ejecución de bloques independientes permite cambiar de base varias veces sin mezclar los resultados.
- **Administración específica del motor → Herramientas Oracle** muestra la PDB y la cuenta activa, las operaciones de apertura y cierre desde la raíz con aprobación explícita y la exportación e importación de tablas mediante directorios del servidor. **Consulta → Plan de ejecución** genera el plan estimado de Oracle e identifica la PDB y el esquema.
- Oracle Free aprobó el cambio de estado de una PDB y el plan estimado con una cuenta restringida. Los controles de Data Pump y de depuración se incluyen para pruebas. El ciclo nativo de exportación e importación y la pausa con lectura de una variable conservan sus verificaciones pendientes. [Matriz de pruebas](docs/TEST_MATRIX.md#oracle-free-23264)
- El canal estable seguía en 0.19.186 tras el fallo de publicación de la 0.19.191. El comparador compacta las acciones secundarias y conserva espacio para la tabla de diferencias al 200 %. El flujo de publicación admite cambios de documentación posteriores a la revisión probada y sigue exigiendo recompilar si cambian el código, la distribución o el proceso de construcción. [Ejecución 0.19.191](https://github.com/alexo8ec/IDE_Bases/actions/runs/48044583148)

## 0.19.191 · Firmas SQL por dialecto

- **Firma de función…** y **Ctrl+Mayús+Espacio** consultan el catálogo de la sesión. La ventana muestra firmas candidatas mientras se escribe y distingue coincidencias exactas y compatibles. La consulta del editor permanece como borrador.
- MySQL y MariaDB leen el esquema de la función y los tipos declarados. SQL Server conserva base, esquema, alias de tipos y retornos de tabla. Oracle resuelve funciones autónomas y paquetes visibles, incluidos argumentos por nombre y valores predeterminados. Las expresiones complejas y los tipos definidos por el usuario conservan la revisión manual cuando su identidad no puede inferirse.
- El alcance de cinco recorridos de DataGrip suma **10/10**. El criterio global de tipos, firmas y refactorización conserva **1/2** hasta verificar referencias de catálogo y renombrados entre archivos en los dialectos restantes. [Comparación por producto](docs/PROFESSIONAL_PARITY_MATRIX.md#019191--comparación-por-recorridos) · [Pruebas](docs/TEST_MATRIX.md#019191--firmas-por-dialecto)

## 0.19.190 · Zoom del 80 % en macOS

- Las instalaciones de macOS sin un zoom explícito usan el 80 %. Elegir **Predeterminado** restablece esa escala en el próximo arranque. El editor, los controles y los iconos que usan el zoom conservan el mismo factor. Windows y Linux mantienen el 100 % predeterminado.
- La firma pública y la notarización se reservan para el último hito de distribución. [Matriz de pruebas](docs/TEST_MATRIX.md#019190--zoom-del-80--en-macos) · [Paridad profesional](docs/PROFESSIONAL_PARITY_MATRIX.md)

## 0.19.189 · Escala de interfaz en macOS

- La escala predeterminada en macOS baja del 90 % al 85 % en puntos lógicos. FlatLaf ajusta los controles Swing y el editor usa el mismo porcentaje. Los iconos dibujados por AdisDB siguen el zoom en macOS y los SVG de FlatLaf conservan su propio escalado.
- **Preferencias → Idioma y apariencia → Zoom de la aplicación** admite **Predeterminado** y **85 %**. Las instalaciones con un porcentaje explícito conservan esa elección. Windows y Linux siguen iniciando al 100 % de manera predeterminada.
- La matriz añade el recorrido gráfico de la barra de consultas con el zoom predeterminado en macOS. El aspecto del paquete debe comprobarse en macOS con pantalla Retina. [Matriz de pruebas](docs/TEST_MATRIX.md#019189--escala-y-paquetes-de-escritorio)

## 0.19.187 · Alcance de la sincronización selectiva

- La comparación de MySQL y MariaDB registra la cuenta, el rol y la definición de ambas tablas. El destino se comprueba de nuevo bajo el bloqueo de las filas antes de escribir. La sesión de escritura debe mantener activas las claves foráneas. Los cambios de los perfiles y recetas programados conservan sus controles de aprobación existentes.
- Si la lectura queda incompleta, falta acceso a las definiciones o estas cambian durante la comparación, el informe sigue disponible y el asistente explica por qué no puede preparar un lote de escritura.
- El paquete 0.19.186 reprodujo una inserción con la definición de destino cambiada. El candidato la bloqueó en MySQL y MariaDB. Los ensayos con MySQL Community y SQL Server Developer terminaron el proceso tras confirmar 250 filas y antes de actualizar el diario. En ambos motores, la reapertura recuperó las 352 restantes, verificó las 301 relaciones compuestas y una segunda ejecución insertó cero filas. SQL Server usó un escritor con permisos por tabla y sin permisos administrativos.
- La publicación remota de 0.19.186 se detuvo en el comparador con escala alta. El candidato separa las entradas y las diferencias con un divisor ajustable y distribuye las acciones en varias filas cuando falta ancho. La cuadrícula reserva el espacio de una fila y la acción de guardar el informe queda visible. [Fallo en CI](https://github.com/alexo8ec/IDE_Bases/actions/runs/47963067981) · [Regresión local](docs/TEST_MATRIX.md#019187--alcance-de-la-sincronización)
- Revisión base `467bd7f6e8f7e3f1239981705bd95ca6e1e3be01`. El manifiesto público de la rama principal declara 0.19.186. El mismo JAR candidato 0.19.187 pasó después la recuperación abrupta en Oracle Free 23.26.4 y la promoción TLS con permisos diferenciados en un staging PostgreSQL 16.9 desechable desde `b236624f4c2067b13b0f3784016722aadadc5095`. Quedan por verificar las recreaciones con definición idéntica y los efectos en relaciones entrantes y disparadores. [Matriz de pruebas](docs/TEST_MATRIX.md#019187--alcance-de-la-sincronización) · [Pruebas pendientes](docs/CRITERIOS_PENDIENTES.md)

## 0.19.186 · Editor semántico y comparación selectiva

- **Proyecto SQL → Símbolos SQL** ofrece navegación desde el cursor, usos entre archivos y renombrado con vista previa. Resuelve tablas, vistas, columnas calificadas y algunas llamadas SQL estáticas. El renombrado comprueba los archivos de la revisión, conserva su codificación y se detiene si detecta sobrecargas, referencias ambiguas o cambios externos en el proyecto.
- PostgreSQL consulta los tipos y conversiones de su catálogo. El desplegable distingue una coincidencia exacta de una candidata por conversión implícita. La inferencia reconoce funciones anidadas con retorno resuelto, operaciones numéricas y argumentos variádicos en los casos cubiertos.
- **Comparar esquemas** deja revisar definiciones en paralelo con doble clic y marcar los cambios que entran al borrador. PostgreSQL añade SQL para columnas ordinarias, tipos integrados y valores predeterminados simples. Las relaciones, tipos de usuario y cambios de rutinas PostgreSQL requieren revisión de su DDL.
- Quedan ampliar la inferencia a otros dialectos, navegar desde el código al catálogo cuando la definición no esté en el proyecto y extender la comparación de DDL a más objetos y motores. [Matriz DataGrip](docs/PROFESSIONAL_PARITY_MATRIX.md#019186--recorridos-frente-a-datagrip) · [Pruebas](docs/TEST_MATRIX.md#019186--editor-y-comparación-estructural)

## 0.19.185 · Sincronización por lotes y revisión de objetos

- **Programar sincronización** admite altas y cambios por lotes en MySQL y MariaDB. En modo bidireccional prevalece el origen para claves compartidas y se copian las filas exclusivas de ambos lados. Las tareas guardadas en versiones anteriores conservan su modo.
- La sincronización por lotes pagina por claves primarias numéricas de tablas InnoDB. Si un lote posterior falla, se conservan los lotes confirmados y se requiere revisión antes de una nueva ejecución.
- **Comparar esquemas** añade la lectura de vistas, disparadores y eventos. Las rutinas compatibles con diferencias se pueden abrir en el editor de destino, que vuelve a validar la definición antes de aplicar el reemplazo. [Guía](docs/DATA_COMPARE.md)

- La matriz de cinco recorridos frente a SQLyog Ultimate alcanza **10/10 en su alcance MySQL/MariaDB**. MySQL 8.4.13 y MariaDB 10.4.32 completaron los ensayos desechables. [Pruebas](docs/TEST_MATRIX.md#019185--paridad-mysql-y-mariadb) · [Matriz competitiva](docs/PROFESSIONAL_PARITY_MATRIX.md)

## 0.19.184 · Sincronización recurrente y comparación de esquemas

- **Tareas programadas → Programar sincronización** usa un mapeo guardado y una aprobación ligada a la receta, las cuentas y las definiciones de ambas tablas. Una ejecución completa puede insertar y actualizar hasta 200 filas en MySQL o MariaDB. Los bloqueos transitorios admiten nuevos intentos y una escritura interrumpida requiere revisión.
- La sincronización manual admite eliminar filas elegidas que solo existen en el destino. Exige un mapeo de todas las columnas, claves foráneas activas y una confirmación adicional.
- **Comparar esquemas** muestra índices nativos y definiciones de rutinas MySQL y MariaDB. Si el servidor rechaza una lectura de índices, muestra **Sin revisar** para esa tabla y conserva el resultado de columnas. [Guía de uso](docs/DATA_COMPARE.md)
- MySQL 8.4.13 y MariaDB 10.4.32 comprobaron el reintento ante un bloqueo, la pausa después de interrumpir el proceso y la conservación de las filas sin confirmar. El instalador y los cinco paquetes de escritorio se generaron con los nombres rastreados en Git. [Manifiesto](dist/update-manifest.json) · [Sumas](dist/SHA256SUMS.txt)
- Quedan la reconciliación bidireccional, la sincronización de tablas de mayor volumen y la comparación completa de vistas, disparadores y eventos. Los cambios de rutinas ya existentes requieren revisión manual. [Matriz competitiva](docs/PROFESSIONAL_PARITY_MATRIX.md) · [Pruebas de la entrega](docs/TEST_MATRIX.md#019184--sincronización-recurrente-y-comparación-de-esquemas)

## 0.19.183 · Candidato de escritorio

- **Preferencias → Idioma y apariencia → Zoom de la aplicación** guarda un ajuste de 80 % a 150 % para el próximo arranque. macOS usa el 90 % inicial y la fuente del sistema. El editor adapta el tamaño del texto. La ventana principal se ajusta al área útil del monitor al abrir o recuperar un espacio de trabajo.
- **Comparación → Comparar tablas o consultas → Sincronizar filas** prepara inserciones y actualizaciones de filas elegidas en una tabla InnoDB de MySQL o MariaDB. Comprueba que la lectura fue completa y que el mapeo selecciona toda la clave primaria de destino. Vuelve a comprobar origen, destino y cuenta antes de confirmar la transacción, y verifica los valores escritos.
- MySQL 8.4.13 y MariaDB 10.4.32 en instancias temporales confirmaron claves compuestas, mapeo de columnas, deriva del origen y destino, reversión ante una colisión, cancelación y restauración de un respaldo de tarea a otra base. La prueba de MySQL abrió una sesión sin catálogo inicial y verificó que la comparación y el restaurador seleccionan la base revisada. Queda probar la interfaz en macOS. [Matriz de pruebas](docs/TEST_MATRIX.md#019183--zoom-y-sincronización-selectiva)
- La cobertura estimada frente a SQLyog en los cinco flujos evaluados es de 8/10. Las tareas reutilizables aún no aplican la sincronización selectiva, y faltan eliminaciones revisadas, manejo de conflictos y pruebas de reconexión del flujo recurrente. [Matriz competitiva](docs/PROFESSIONAL_PARITY_MATRIX.md)
- Los paquetes de escritorio y sus manifiestos quedaron en los archivos rastreados de `dist`. [Manifiesto](dist/update-manifest.json) · [Sumas](dist/SHA256SUMS.txt)

## 0.19.182 · Actualización de escritorio

- La versión de escritorio incorpora las revisiones de claves foráneas en PostgreSQL y SQL Server, la recuperación de credenciales de conexión y los informes HTML de comparación.
- El canal de escritorio conserva los nombres fijos de los paquetes para Windows x64, Debian x64 y ARM64, y macOS Intel y Apple Silicon. Las novedades del actualizador se corresponden con esta entrega. [Historial](CHANGELOG.md#019182--relaciones-revisadas-reconexión-y-comparación) · [Matriz de pruebas](docs/TEST_MATRIX.md#019182--actualización-de-escritorio)

## En desarrollo · Creación y eliminación revisadas de claves foráneas en PostgreSQL

- El diseñador muestra el rol efectivo, el destino y el SQL. La creación compara los identificadores de las tablas y columnas antes y después de aplicar el DDL dentro de la misma transacción. La eliminación adquiere el bloqueo de la tabla hija y comprueba la identidad y los metadatos de la clave antes de borrar la restricción.
- Una aprobación se usa una sola vez. Cambiar de rol o recrear una tabla o clave invalida la revisión anterior. La auditoría registra la decisión y el resultado sin copiar las definiciones ni las filas.
- El formulario ajusta su tamaño y posición al área útil de la pantalla y mantiene las acciones fuera de la zona de desplazamiento. [Matriz de pruebas](docs/TEST_MATRIX.md#en-desarrollo--creación-y-eliminación-revisadas-de-claves-foráneas-en-postgresql)
- El candidato local 0.19.181 incluye el instalador y ZIP de Windows x64, los paquetes Debian x64 y ARM64 y los ZIP de macOS Intel y Apple Silicon. Windows y Debian verificaron el lanzamiento. Los ZIP de macOS pasaron la comprobación de contenido y arquitectura. [Archivos y sumas](build/qa-postgres-relationship/final-dist/SHA256SUMS.txt)

## En desarrollo · Creación y eliminación revisadas de claves foráneas en SQL Server

- El diseñador muestra la cuenta efectiva de la base destino, el esquema y el SQL antes de crear, sustituir o eliminar una relación. La consulta del usuario conserva la base activa del editor. La ejecución mantiene la sesión física y rechaza revisiones usadas o hechas con otro usuario o contexto.
- La creación comprueba la identidad de ambas tablas y de las columnas seleccionadas dentro de la transacción. La eliminación comprueba la identidad y definición de la restricción antes y después de adquirir el bloqueo. Las comprobaciones evitan que una confirmación antigua actúe sobre un objeto recreado con el mismo nombre.
- El registro distingue creación, sustitución y eliminación. SQL Server conserva la validación de los datos y sus permisos efectivos. [Matriz de pruebas](docs/TEST_MATRIX.md#en-desarrollo--creación-y-eliminación-revisadas-de-claves-foráneas-en-sql-server)

## En desarrollo · Informes de tablas y consultas comparadas

- El comparador mapeado identifica por separado la cobertura de origen y destino. Si el límite impide confirmar una ausencia, la interfaz y el informe dicen **sin determinar**. Los conteos que solo representan una parte de los hallazgos se muestran como mínimos. Los cambios por columna se cuentan incluso cuando la muestra de diferencias ya alcanzó 200 entradas.
- La ventana descarta un resultado si cambian los orígenes, el SQL, el límite o el mapeo mientras se compara. Las pestañas **Mapeo de columnas** y **Diferencias** mantienen visible el resultado en una ventana compacta.
- La ventana, el programador y la CLI reutilizan el informe HTML de cobertura y conteos. El HTML excluye el SQL, las claves y los valores. El JSON conserva su formato anterior y añade la cobertura por lado y los conteos por columna. El programador guarda el HTML junto al JSON. [Matriz de pruebas](docs/TEST_MATRIX.md#en-desarrollo--informes-de-tablas-y-consultas-comparadas)

## En desarrollo · Creación de bases desde el Explorador

- **Nueva base de datos** muestra el servidor, la cuenta efectiva y el SQL. La confirmación exige el nombre exacto. El ejecutor comprueba de nuevo la sesión física, el contexto y el estado de la transacción antes de crear la base. Los nombres se validan con el límite del motor para impedir el truncamiento de PostgreSQL. H2 indica cómo crear la base al configurar la conexión por archivo.
- El registro local correlaciona la autorización y el resultado. Si se pierde la respuesta después del envío, la sesión exige reconectar y comprobar si la base existe. PostgreSQL verificó ese caso después de aplicar una creación real en el clúster temporal. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--creación-de-bases-desde-el-explorador)
- Los lanzadores de compilación y pruebas en Windows pasan la lista de archivos a `javac` mediante un archivo de argumentos. El árbol de fuentes con rutas absolutas superaba el límite de longitud del proceso de Windows.

## En desarrollo · Llavero de macOS y reconexión

- Al editar un perfil se distingue una entrada ausente de una entrada que el almacén seguro no permite leer. Guardar un formulario con el campo vacío conserva la entrada. El almacén solo recibe una orden de borrado desde el formulario cuando se desmarca explícitamente el guardado. La lectura y la prueba de conexión consultan el almacén en segundo plano.
- Guardar y conectar con un perfil intacto y sin credenciales nuevas reutiliza la sesión abierta. Si hay que abrir una sesión y falta una credencial marcada para recordar, se solicita antes de iniciar JDBC. El reintento tras el código 1045 de MySQL o MariaDB también funciona con mensajes localizados cuando el intento envió una contraseña vacía. [Matriz de pruebas](docs/TEST_MATRIX.md#en-desarrollo--llavero-de-macos-y-reconexión)
- El guardado en el Llavero usa la entrada estándar de `security` y comprueba el valor desde una nueva lectura. Los perfiles conservan sus identificadores y las entradas anteriores siguen disponibles. Se pide una contraseña si una entrada de la versión anterior está vacía o el Llavero deniega la lectura.
- Si MySQL o MariaDB rechaza un intento sin contraseña, AdisDB ofrece ingresarla una vez y conserva la credencial SSH de ese intento. Al conectarse correctamente, guarda las credenciales que se hayan marcado para recordar. El ensayo del Llavero real requiere un Mac con el Llavero desbloqueado.

## En desarrollo · Control de sesiones y tareas programadas

- El monitor vuelve a comprobar el servidor, la sesión física, el usuario efectivo y la identidad de la sesión seleccionada antes de actuar. Para cancelar, también comprueba la identidad de la consulta activa. La auditoría registra el resultado y una huella, sin guardar el SQL observado.
- En SQL Server, el monitor ofrece **Cerrar sesión** para una sesión ajena y reserva **Cancelar consulta** para motores que pueden interrumpir una consulta sin desconectar al usuario. En MySQL, la acción depende de que Performance Schema identifique la consulta activa. El monitor conserva la lectura de sesiones cuando esos datos de instrumentación no están disponibles.
- El programador verifica otra vez los perfiles aprobados antes de registrar y ejecutar una escritura. Las pruebas cambiaron el perfil al preparar una conexión. El script y la migración se detuvieron antes de modificar las tablas de prueba. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--control-de-sesiones-y-tareas-programadas)

## En desarrollo · Respaldo SQL desde el editor

- El diálogo de MySQL y MariaDB permite incluir tablas del mismo esquema necesarias para claves foráneas y escrituras directas de los disparadores seleccionados. Muestra el alcance ampliado antes de guardar. El diagnóstico de un respaldo que crea una sola tabla con un nombre distinto al de los `INSERT` indica ambos nombres y líneas. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--respaldo-sql-desde-el-editor)
- Consulta SQL usa la comprobación del importador antes de preparar la ejecución de un respaldo completo de MySQL o MariaDB. Si los `INSERT` apuntan a una tabla distinta de la que crea el archivo, muestra el nombre y la línea en **Mensajes**. Los respaldos de solo datos pueden seguir cargándose sobre tablas existentes. [Prueba](tests/com/nexodb/ui/SqlTransferWindowTest.java)
- El diagnóstico de las claves foráneas que el motor rechaza al crear una tabla conserva el mensaje técnico y explica qué revisar en la definición, el índice y los tipos de la tabla referenciada. [Prueba](tests/com/nexodb/db/SqlScriptReaderTest.java)

## En desarrollo · Reanudación en Oracle y SQL Server

- La migración por lotes consulta grupos de hasta 50 claves en SQL Server cuando los tipos y el ancho de las columnas lo permiten. Conserva las confirmaciones de 250 filas.
- En LocalDB 17.0.4025.3 se interrumpió y reanudó una copia de 50.002 filas. Una sesión independiente borró una fila, editó otra e insertó una adicional. La copia repuso la fila borrada, conservó los otros cambios y verificó 25.001 claves foráneas compuestas. La cuenta de traslado tenía permisos sobre las dos tablas y SQL Server rechazó su lectura de una tercera. [Registro](build/qa-sqlserver-checkpoint-load/localdb-restricted.log)
- El guardado del avance reintenta reemplazar el archivo cuando Windows lo tiene ocupado. Una prueba con un archivo abierto comprobó que el reemplazo funciona al liberar el bloqueo y conserva el registro anterior si el bloqueo persiste. [Prueba](tests/com/nexodb/db/RelatedTransferCheckpointTest.java)
- Oracle Free 23.26.4 agrupó hasta 50 búsquedas por clave y conservó las confirmaciones de 250 filas. Una sesión externa bloqueó la tabla durante el reintento y Oracle devolvió `ORA-00054`. AdisDB identificó la tabla, conservó las 750 filas ya confirmadas y pudo reanudar después de liberar el bloqueo. El destino verificó 50.002 filas de origen y 25.001 relaciones compuestas con un usuario de destino que solo podía leer e insertar en las dos tablas elegidas. [Registro](build/qa-oracle-toolbar-native/oracle-checkpoint-native/debian-console.log)
- SQL Server 2022 CU15 Developer verificó la misma carga con una cuenta restringida y esperas variables en el tráfico TCP. Los ensayos de carga quedaron incorporados a los trabajos de Oracle y SQL Server de la matriz de CI. [Registro](build/qa-oracle-toolbar-native/sqlserver-checkpoint-native/debian-console.log) · [Matriz](.github/workflows/labs.yml)
- La repetición de Oracle con demora en TCP completó la carga en 109,9 s. En la misma instancia, la barra de Consulta SQL cambió de esquema al 200 % y la consulta devolvió los datos del esquema seleccionado. El usuario de la prueba solo tenía permiso de lectura sobre la tabla del otro esquema. [Registro](build/qa-oracle-toolbar-native/oracle-checkpoint-network-toolbar/debian-console.log)

## 0.19.181 · Pestañas SQL independientes

- Cada consulta aparece en la fila principal, junto a las pestañas de proyecto, DevOps y otras herramientas. Conserva el texto, los resultados y las preferencias de lectura al alternar.
- La prueba de escritorio ejecutó consultas con límites distintos en H2, abrió una herramienta entre ambas y cerró una consulta vacía. También verificó los menús a escala del 200 %. [Prueba](tests/com/nexodb/ui/QueryCommandBarWindowTest.java)

- Se pueden soltar archivos SQL sobre el editor o la fila de pestañas. Se conserva el texto de la consulta anterior y las operaciones de copiar y pegar. [Prueba](tests/com/nexodb/ui/QueryCommandBarWindowTest.java)
- El importador de respaldos MySQL y MariaDB detecta el desajuste entre tablas creadas y destinos de los INSERT antes de ejecutar. Una instancia MariaDB 12.3 comprobó el rechazo del archivo sintético incoherente y la restauración correcta de 1.205 filas, relaciones y disparadores desde el respaldo original. [Registro](build/qa-flat-sql-tabs-019181/mariadb-candidate-backup.log)

- Windows se actualizó de 0.19.180 a 0.19.181. En Debian x64 y ARM64, los paquetes finales se instalaron, arrancaron con una cuenta de prueba y pasaron la prueba de pestañas y archivos SQL al 200 %. Los paquetes de macOS Intel y Apple Silicon coinciden con el manifiesto y queda pendiente probar su arranque. [Distribución](build/qa-flat-sql-tabs-019181/package-check.log) · [Debian x64](build/qa-linux-x64/run-toolbar-x64-019181/debian-console.log) · [Debian ARM64](build/qa-linux-x64/run-toolbar-arm64-019181/debian-console.log)

## 0.19.180 · Contexto de Consulta SQL por motor

- La barra muestra el motor detectado por JDBC y el contexto de la sesión. El selector ofrece esquemas en H2 y Oracle, catálogos en MySQL, MariaDB y SQL Server y un contexto fijo en PostgreSQL y SQLite. La base diferente de PostgreSQL se abre desde el Explorador.
- Se probó con motores reales la conexión a la base de PostgreSQL, el cambio de base y la ejecución en SQL Server LocalDB, MySQL y MariaDB, el cambio de esquema con nombres sensibles a mayúsculas en H2 y la lectura del archivo SQLite. [Matriz de pruebas](docs/TEST_MATRIX.md#019180--barra-de-consulta-por-motor)

- La batería de Windows pasó y la actualización de 0.19.179 a 0.19.180 completó la transición. Los cinco paquetes incorporan las mismas 1.322 entradas del JAR y Git rastrea los 18 archivos de distribución. Los manifiestos seleccionan cada variante y verifican su SHA-256. [Registro](build/qa-query-engine-019180/package-check.log)

## 0.19.179 · Barra superior de consulta

- Se movieron las acciones de Consulta SQL a la barra global. Las demás herramientas muestran las acciones generales y, desde Consulta SQL, el menú **Conexiones** da acceso al explorador y a las operaciones de conexión.
- Cada documento conserva el límite de filas y el modo de solo lectura mientras está abierto. Los controles del catálogo, Auto-commit, Commit y Rollback siguen operando sobre la sesión activa. [Prueba de escritorio](tests/com/nexodb/ui/QueryCommandBarWindowTest.java)
- El actualizador de Windows pasó de 0.19.178 a 0.19.179. Los cinco paquetes incorporan las mismas 1.321 entradas verificadas en el JAR y Git rastrea los 18 archivos de distribución. [Verificación](build/qa-query-toolbar-019179/package-check.log)

## 0.19.178 · Búsqueda de datos y revisión de migraciones

- **Buscar datos** muestra el alcance, las tablas marcadas, el progreso y la cancelación. Es posible filtrar nombres, marcar las tablas visibles y abrir un resultado con Enter. La búsqueda usa una conexión auxiliar de lectura y verifica la identidad antes de presentar los resultados. [Prueba gráfica](tests/com/nexodb/ui/DataSearchWindowTest.java)
- El servidor MCP de revisión se inicia con una carpeta elegida por el operador. Devuelve un resumen del artefacto y la verificación de su aprobación. La negociación, los límites de mensajes y la auditoría acotada pasaron en la prueba local. [Verificador](tools/verify-mcp-migration.py)
- El actualizador de Windows pasó de 0.19.177 a 0.19.178. Los cinco paquetes incluyen el mismo JAR verificado y Git rastrea los 18 archivos de distribución. [Paquetes verificados](build/qa-data-search-mcp-019178/package-check.log)

## 0.19.177 · Consultas y planes nativos de MongoDB

- El Explorador NoSQL usa las interfaces públicas del controlador oficial para el catálogo y los cursores. La agregación aplica un límite en el servidor, cierra el cursor y rechaza las etapas de escritura. En el navegador se pueden listar bases antes de elegir una colección.
- **Ver plan de consulta** presenta los operadores de MongoDB y el JSON del plan. **Medir ejecución** incorpora los documentos devueltos, los documentos examinados y las claves examinadas. El resultado de la prueba nativa pasó de 1.000 documentos examinados a uno tras crear un índice de prueba. [Matriz de pruebas](docs/TEST_MATRIX.md#019177--consultas-y-planes-nativos-de-mongodb)
- La cuenta de lectura de MongoDB 8.0.17 consultó el catálogo, aplicó filtro, proyección y orden, y obtuvo el plan. El servidor rechazó una escritura de esa cuenta. El explorador también rechazó `$out` y `$merge` con una cuenta de prueba que tenía permiso de escritura. [Laboratorio](tools/verify-mongo-desktop.py)
- Los cinco paquetes del actualizador contienen 1.314 entradas idénticas a las verificadas. Pasó la transición local de Windows desde 0.19.176 y Git rastrea los 18 archivos de entrega. [Verificación de paquetes](build/qa-mongo-query-plans-019177/package-check.log)

## 0.19.176 · Revisión SQL y bloqueos de PostgreSQL

- **Asistente de IA → Revisión SQL** clasifica el borrador por dialecto mientras se edita. Distingue lecturas aparentes, cambios de sesión y operaciones que requieren revisión. Señala por línea referencias que el análisis local puede comprobar. La configuración del proveedor queda en su propia pestaña. La regresión cubre un proveedor simulado y una ventana compacta al 200 %. [Prueba gráfica](tests/com/nexodb/ui/AiRequestReviewWindowTest.java)
- **PostgreSQL → Administración del motor → Bloqueos** muestra el PID en espera, quién lo bloquea, el evento y la edad de la consulta. La conexión auxiliar comprueba la base y el rol. En PostgreSQL 16.9 se observó una espera real y su desaparición al liberar la transacción, con una prueba adicional de visibilidad para un rol restringido. [Prueba nativa](tests/com/nexodb/db/NativePostgresLockMonitorTest.java)
- En Debian x64 y ARM64, `dpkg -i` instaló la 0.19.175. La extracción temporal con cuenta restringida falló por los permisos de los directorios de licencias de Java. El paquete ajusta el permiso del propietario en esos directorios y la prueba escribe su registro en la carpeta temporal. [Matriz de pruebas](docs/TEST_MATRIX.md#019176--revisión-sql-y-bloqueos-de-postgresql)
- La batería de Windows pasó y los cinco paquetes del actualizador contienen 1.311 entradas idénticas. Se verificaron los SHA-256, la actualización desde 0.19.175 y los 18 archivos de distribución rastreados. [Registro](build/qa-review-and-locks-019176/package-check.log)

## 0.19.175 · Tareas guardadas en la CLI y empaquetado Debian

- `--cli task list` enumera las tareas de la cuenta activa. `--cli task run <id>` devuelve el resultado y la ruta del informe en JSON. Usa la exclusión del programador y las revisiones existentes de perfiles, destinos y archivos. Una escritura interrumpida conserva su marca de revisión.
- En SQLite se verificaron la transferencia de dos tablas relacionadas, la repetición sin duplicados, la restauración de un respaldo de la CLI mediante una tarea SQL revisada y el rechazo de una receta modificada. El informe de migración ahora incluye los totales de filas insertadas, faltantes y diferentes.
- Debian dejó al descubierto un error en el orden de las entradas del archivo. El empaquetador emite cada carpeta antes de su contenido y el verificador comprueba el orden. La matriz de escritorio usa `dpkg --unpack` en un directorio desechable para reproducir ese control. [Matriz de pruebas](docs/TEST_MATRIX.md#019175--tareas-guardadas-en-la-cli-y-empaquetado-debian)
- En la revisión gráfica de Debian, las instrucciones de teclado del centro de comandos se cortaban al 200 %. La ayuda y el contador pasan a renglones propios. [Prueba del ajuste](build/qa-linux-x64/run-palette-019175/debian-console.log)
- En Windows, un proceso de PostgreSQL mantenía abierto un archivo y podía impedir que se eliminara la instancia temporal. El ensayo espera a que PostgreSQL acepte la autenticación, atiende la cancelación durante la preparación y comprueba el cierre de sus procesos. Pasaron tres ensayos sucesivos con PostgreSQL 16.9, incluidos el inicio cancelado, la eliminación de la instancia y el rechazo de un respaldo modificado. [Última repetición](build/qa-task-cli-019175/pg-rehearsal-cleanup/native-3.log)
- Los cinco paquetes del actualizador contienen las mismas 1.299 entradas comprobadas. Se verificaron los 18 archivos de Git y la actualización local de Windows desde 0.19.174. [Verificación](build/qa-task-cli-019175/package-check.log)
- Debian 12 instaló los archivos exactos en x64 y ARM64. Desde una cuenta de prueba se comprobaron el lanzador, el centro de comandos, DevOps en ventana compacta, el diseñador, el panel de operaciones y las tareas CLI de SQLite. [Debian x64](build/qa-linux-x64/run-x64-019175-desktop/debian-console.log) · [Debian ARM64](build/qa-linux-x64/run-arm64-019175-desktop/debian-console.log)

## 0.19.174 · Centro de comandos

- El centro busca varias palabras por nombre, grupo o detalle. Reconoce la búsqueda sin tildes y los atajos escritos. Las flechas y las teclas de página desplazan la selección desde el campo de búsqueda. Enter ejecuta el elemento elegido y Escape cierra.
- Al volver a abrirlo desde la misma ventana, AdisDB trae al frente el centro existente. Se verificaron el estado vacío, los nombres accesibles, la ejecución del elemento seleccionado y la visibilidad de los atajos al 200 %. **Ensayar restauración** se incluyó en sus resultados. [Pruebas](docs/TEST_MATRIX.md#019174--centro-de-comandos)
- Los cinco paquetes contienen las mismas 1.295 entradas del JAR probado. Se verificaron el arranque de Windows, la actualización desde 0.19.173 y los 18 archivos rastreados de escritorio. El control de archivos de esta versión carecía de una prueba de instalación con `dpkg`. [Paquetes](build/qa-command-palette-019174/package-check.log)

## 0.19.173 · Comparación de planes y respaldo a ensayo

- **Query Store → Comparar planes** abre dos planes de la consulta elegida manteniendo su base, el intervalo y el usuario efectivo. La lectura usa una conexión auxiliar y rechaza un plan inexistente, restringido o de otra consulta.
- **Operadores** muestra los cambios por posición, con el acceso al objeto, el índice, el predicado y las filas estimadas. **Actividad por plan** muestra conteos y medias ponderadas de duración, CPU y lecturas lógicas. Se verificó en LocalDB 17.0.4025.3 con un recorrido en Windows al 200 %.
- Al terminar un respaldo portátil con estructura, el diálogo puede abrir el ensayo con la ruta lista. La prueba gráfica creó un respaldo H2 desde la aplicación, verificó el manifiesto y restauró dos filas. La conexión auxiliar conserva la base H2 en memoria y evita cargar un catálogo vacío desde otro cargador JDBC. [Matriz de pruebas](docs/TEST_MATRIX.md#019173--comparación-de-planes-y-respaldo-a-ensayo)
- Los cinco paquetes contienen las mismas 1.294 entradas del JAR probado. Se verificaron el arranque de Windows, la actualización desde 0.19.172, los SHA-256 y los 18 archivos rastreados por Git. [Paquetes](build/qa-query-store-compare-019173/package-check.log)

## 0.19.172 · Ensayo de restauración local

- **Herramientas avanzadas → Ensayar restauración** abre el respaldo SQL portátil y su manifiesto SHA-256. Permite cancelar mientras trabaja y presenta tablas, vistas, sentencias y filas esperadas y restauradas. El diálogo de respaldo SQL portátil genera el manifiesto al guardar.
- PostgreSQL puede usar un servidor temporal sobre un puerto local con una cuenta de restauración que carece de privilegios de administrador. La carpeta `bin` se elige en la interfaz o mediante `--pg-bin` en la CLI. Si se deja vacía se selecciona el proveedor Docker.
- PostgreSQL 16.9 verificó el respaldo portátil de un esquema con un nombre Unicode, restauró los valores de texto y binarios y rechazó una referencia huérfana. El ensayo de escritorio y CLI comprobaron el conteo de dos filas y la limpieza del directorio. La interfaz canceló un ensayo y rechazó un archivo que cambió después de generar su manifiesto. [Matriz de pruebas](docs/TEST_MATRIX.md#019172--ensayo-de-restauración-local)
- Los cinco paquetes contienen las mismas 1.281 entradas del JAR probado. Pasaron el instalador, el arranque de Windows, la transición desde 0.19.171, los SHA-256 y la comprobación de los 18 archivos rastreados por Git. [Paquetes](build/qa-backup-rehearsal-019172/package-check.log)

## 0.19.171 · Relaciones entre bases y navegación por teclado

- El diseñador ER permite cambiar el destino de una clave foránea entre bases MySQL y MariaDB. El selector lista las tablas de la base elegida y lee las columnas de la tabla seleccionada en una conexión auxiliar que conserva la cuenta y el rol. Antes de reemplazar la restricción se vuelve a comprobar la definición original.
- En MariaDB 10.4.32, el diseñador cambió una relación compuesta entre bases con tablas homónimas. La primera confirmación se canceló. Al confirmar el SQL calificado, la nueva relación aplicó la cascada y la revisión anterior fue rechazada.
- En el plan visual, las flechas avanzan entre operadores o recorren padre e hijo. Inicio y Fin van a los extremos. La selección expone el nombre del operador y mueve la vista cuando el operador queda fuera de la ventana.
- En MariaDB, tanto el botón **Cancelar** como Escape cancelaron una consulta activa y permitieron ejecutar la siguiente en la misma sesión. La revisión reprodujo que Escape podía atender una tarea pendiente de autocompletado en 0.19.170. [Matriz de pruebas](docs/TEST_MATRIX.md#019171--relaciones-entre-bases-y-navegación-por-teclado)
- Los cinco paquetes contienen las mismas 1.276 entradas del JAR probado. Pasaron el arranque, la transición de Windows desde 0.19.170, los SHA-256 y la comprobación de 18 archivos rastreados por Git. [Paquetes](build/qa-model-keyboard-019171/package-check.log)

## 0.19.170 · Query Store y planes históricos de SQL Server

- **Administración del motor → Query Store** abre un panel con el estado de captura, la cuota, las ejecuciones, el número de planes, la duración y el CPU acumulados. El periodo admite 1, 24 o 168 horas. La tabla muestra hasta 100 consultas completadas ordenadas inicialmente por duración acumulada y la última ejecución en UTC.
- Seleccionar una fila permite ver el SQL capturado o abrir su último plan histórico en el visor. El visor distingue las métricas agregadas de los costos del plan, abre el XML registrado en modo de lectura y adapta el separador y el contraste del diagrama a la ventana.
- El lector usa una conexión auxiliar con la misma base, login y usuario efectivo. Rechaza un cambio de contexto, respeta el texto restringido y limita el tamaño del plan. La prueba de LocalDB 17.0.4025.3 con JDBC 13.2.1 verificó una consulta capturada, el estado desactivado, la restricción de usuario y el mismo conteo de ejecuciones después de abrir el plan.
- Quedan la verificación en SQL Server de servidor, el diagnóstico de SQL Server Agent y la comparación entre planes históricos. [Matriz de pruebas](docs/TEST_MATRIX.md#019170--query-store-y-planes-históricos-de-sql-server)
- Los cinco paquetes coincidieron con las 1.271 entradas del JAR probado. Se verificaron los SHA-256, el arranque de Windows, la actualización desde 0.19.169 y los 18 archivos rastreados por Git. [Paquetes](build/qa-query-store-019170/package-check.log)

## 0.19.169 · Revisión de solicitudes de IA y plazos independientes

- **Generar propuesta** abre una revisión del proveedor, el destino y el cuerpo exacto. La interfaz comprueba de nuevo la conexión y el contenido después de la confirmación. Una lectura de catálogo que termina después de cambiar de conexión exige una nueva revisión.
- **Abrir SQL en consulta nueva** conserva la conexión y la base de la solicitud aprobada. El editor abre un borrador y aplica sus controles de ejecución habituales.
- La auditoría de las solicitudes registra hora, proveedor y resultado. La prueba con Vicky simulado en el equipo verificó que cancelar no transmite datos, que el cambio de conexión impide el envío, que el JSON recibido equivale al confirmado y que el borrador conserva el origen.
- El registro de operaciones usa varios trabajadores para los vencimientos. Una prueba mantuvo bloqueada una cancelación mientras vencía el plazo de otra conexión. [Matriz de pruebas](docs/TEST_MATRIX.md#019169--revisión-de-solicitudes-de-ia-y-plazos-independientes)
- Los cinco paquetes coincidieron con las 1.256 entradas del JAR probado. Se verificaron los SHA-256, el arranque de Windows, la actualización desde 0.19.168 y los 18 archivos rastreados por Git. [Paquetes](build/qa-ai-review-019169/package-check.log)

## 0.19.168 · Operaciones en segundo plano y cancelación del editor

- El panel separa las acciones, la cuadrícula y el resumen. Los límites se aplican desde un diálogo con etiquetas. La actualización conserva la selección ordenada y publica un solo evento de tabla.
- La cancelación desde el editor y el historial conserva la sentencia asociada a esa ejecución y deja libre la interfaz. El editor espera a que termine la cancelación del controlador para aceptar otra consulta. No se ejecutan las sentencias siguientes del lote cancelado.
- Una cancelación lenta deja libre el registro global. Otra conexión pudo completar su tarea durante la espera y el reintento se activó al terminar la limpieza. También se comprobó el estado de tiempo agotado antes de obtener un turno.
- PostgreSQL 16.9 con TLS canceló una consulta en ejecución y el editor reutilizó el mismo proceso de servidor en la siguiente consulta. La regresión de DevOps volvió a pasar con 220 tablas. [Registro nativo](build/qa-operations-019168/postgres.log)
- SQL Server LocalDB 17.0.4025.3 canceló una consulta bloqueada por otra transacción. La sesión original quedó disponible en el editor. [Registro LocalDB](build/qa-operations-019168/localdb.log)
- El panel pasó en Windows en inglés, con tema oscuro y al 200 %. Quedan el recorrido gráfico en Linux y macOS y repetir la cancelación nativa en MySQL, Oracle y SQL Server de servidor. [Matriz de pruebas](docs/TEST_MATRIX.md#019168--operaciones-en-segundo-plano-y-cancelación-del-editor)
- Los cinco paquetes coincidieron con las 1.255 entradas del JAR probado. Se verificaron SHA-256, el arranque de Windows, la actualización desde 0.19.167 y los archivos rastreados por Git. [Paquetes](build/qa-operations-019168/package-check.log)

## 0.19.167 · DevOps por esquema en SQL Server

- Database DevOps permite elegir el esquema en SQL Server y abrir revisiones independientes dentro de la misma base. La comparación y la verificación de tablas conservan ese alcance. Las claves foráneas mantienen el esquema del objeto referenciado.
- La lectura auxiliar comprueba el usuario de base y el login antes de leer el catálogo. Los archivos Git con nombres explícitamente calificados se filtran por esquema y base. Las declaraciones implícitas, múltiples o dinámicas conservan cobertura parcial.
- LocalDB 17.0.4025.3 pasó el recorrido desde la ventana principal con dos esquemas, tablas homónimas, claves entre esquemas y un repositorio temporal. El SQL de verificación pasó en el esquema correcto y falló con el código 50001 cuando faltaba la tabla. PostgreSQL también pasó la regresión bajo bloqueo del catálogo. Queda repetir el flujo en SQL Server de servidor. [Matriz de pruebas](docs/TEST_MATRIX.md#019167--devops-por-esquema-en-sql-server)
- La promoción de los archivos de distribución reintenta los bloqueos temporales de escritura de Windows. La prueba local liberó el archivo durante el reintento y verificó el contenido generado.
- Los cinco paquetes coinciden con las 1.254 entradas del JAR probado. Se verificaron SHA-256, el arranque de Windows, la actualización desde 0.19.166 y los 18 archivos de distribución rastreados por Git. Queda ejecutar este corte en Linux y macOS. [Verificación de paquetes](build/qa-devops-sqlserver-019167/package-check.log)

## 0.19.166 · Esquema PostgreSQL y concurrencia en DevOps

- DevOps muestra la base y el esquema activo de PostgreSQL y lee solo las tablas y vistas de ese esquema. La verificación SQL usa el esquema revisado y el diseñador pide comparar de nuevo si cambia.
- La sesión auxiliar comprueba que comparte el rol activo del editor. Se vuelve a comprobar el contexto antes de mostrar los resultados. Si cambia el esquema, se descarta la carpeta de migración sugerida de la comparación anterior.
- PostgreSQL 16.9 verificó 220 tablas, objetos homónimos entre esquemas y un bloqueo de catálogo. Otra sesión completó su consulta durante el bloqueo. Se recuperó la comparación al reintentar, con un heap máximo de 128 MiB en el laboratorio. [Matriz de pruebas](docs/TEST_MATRIX.md#019166--esquema-postgresql-y-concurrencia-en-devops)
- Pasaron la batería de Windows, la regresión de firmas de PostgreSQL y la actualización local desde 0.19.165. Los cinco paquetes contienen el JAR verificado. [Registro de paquetes](build/qa-devops-postgres-019166/package-check.log)

## 0.19.165 · Cancelación y actualización de Database DevOps

- Al cancelar, el panel conserva las filas de la última comparación y espera a que termine de liberar su conexión antes de permitir otro intento. El cierre de la conexión auxiliar se hace en segundo plano. La sesión principal sigue disponible.
- **Comparar ahora** descarta la caché del catálogo de la conexión que hará la lectura. Cada comparación entrega sus filas, cobertura y revisión de tres vías juntas. Cerrar la pestaña cancela el trabajo que le pertenece.
- Las pruebas simularon un catálogo ocupado, una conexión auxiliar que tarda en cerrarse y el cierre de una pestaña durante una lectura. Pasaron la comprobación de respuesta de la interfaz y la comparación posterior con metadatos nuevos. [Matriz de pruebas](docs/TEST_MATRIX.md#019165--cancelación-y-actualización-de-database-devops)
- Pasaron la batería Windows y la actualización local desde 0.19.164. Los cinco paquetes contienen el JAR verificado. [Registro de paquetes](build/qa-devops-cancellation-019165/package-check.log)

## 0.19.164 · Database DevOps en ventanas compactas

- El área central se puede desplazar para alcanzar el selector y la pestaña **Tres vías**. El separador mantiene espacio para ajustar las listas y las definiciones. El mensaje y las acciones de migración permanecen en el pie de la ventana.
- Las tablas reciben cada resultado de una vez. Una prueba con 2.000 diferencias confirmó un solo evento de carga, mantuvo accesibles ambas listas en 900 × 620 al 200 % y guardó una resolución desde **Usar base**.
- El verificador multiplataforma incluye la prueba de DevOps. El recorrido gráfico pasó en Windows. Queda ejecutarlo en Linux y macOS. [Matriz de pruebas](docs/TEST_MATRIX.md#019164--database-devops-en-ventanas-compactas)
- Pasaron la batería Windows y la actualización local desde 0.19.163. Los cinco paquetes contienen el JAR verificado. [Registro de paquetes](build/qa-devops-compact-019164/package-check.log)

## 0.19.163 · Firmas de funciones SQL Server

- El editor lee las funciones escalares y las que devuelven tablas de las vistas de catálogo de SQL Server. Una llamada con base, esquema y función conserva su destino aunque exista una función homónima en el catálogo activo.
- La ventana muestra alias de tipo, longitudes y precisión obtenidos del catálogo. Los alias cuya compatibilidad exacta no se puede comprobar se muestran como candidatas. La lectura auxiliar conserva la base del editor y comprueba el usuario activo.
- LocalDB 17.0.4025.3 pasó los casos con funciones homónimas, alias de tipo y retorno de tabla, y rechazó un usuario distinto en la conexión auxiliar. También se probó el menú real con tema oscuro, inglés y escala al 200 %. Queda repetir las pruebas en SQL Server de servidor. [Matriz de pruebas](docs/TEST_MATRIX.md#019163--firmas-de-funciones-sql-server)
- Pasaron la batería Windows, la regresión nativa de PostgreSQL y la actualización local desde 0.19.162. Los cinco paquetes conservan el JAR verificado. [Registro de paquetes](build/qa-sqlserver-signatures-019163/package-check.log)

## 0.19.162 · Firmas de funciones PostgreSQL

- En el editor, coloca el cursor en una llamada y elige **Firma de función…**. La ventana lista las firmas, el tipo de retorno y el resultado de la resolución. Selecciona una fila para copiar la firma con los argumentos opcionales y variádicos.
- AdisDB consulta el catálogo con una conexión auxiliar de solo lectura. Comprueba que comparte la base y el rol de la consulta, reproduce el orden de esquemas y descarta el resultado si cambia el contexto. El análisis usa identidades de tipo de PostgreSQL. Los argumentos ambiguos o de tipo desconocido se presentan como candidatos.
- PostgreSQL 16.9 verificó dominios homónimos, arreglos, alias, tipos numéricos, argumentos nombrados y opcionales, y que la función bajo inspección quedó sin ejecutar. En Windows, una firma de 14 argumentos mantuvo la ventana dentro de su ancho con tema oscuro, inglés y escala al 200 %. [Matriz de pruebas](docs/TEST_MATRIX.md#019162--firmas-de-funciones-postgresql)
- El verificador de escritorio incorpora el cambio de idioma, la barra del editor en ventanas estrechas y la comparación de tablas seleccionadas a las pruebas gráficas de CI. Estos recorridos pasaron en Windows. Queda ejecutarlos en Linux y macOS.
- Pasaron la batería Windows, la regresión nativa de modelado en PostgreSQL y LocalDB y la actualización local de Windows desde 0.19.161. Los cinco paquetes de escritorio contienen el JAR verificado. [Informe de paquetes](dist/publication-report.json)

## 0.19.161 · Relaciones PostgreSQL entre esquemas

- El diagrama permite abrir una relación existente, elegir otro esquema y revisar la definición. Solo se leen las columnas de la tabla seleccionada. Los identificadores entre comillas conservan sus mayúsculas.
- El borrador queda vinculado a la conexión y a la base de PostgreSQL. El SQL generado vuelve a comprobar la definición tras tomar el bloqueo. Si cambia el rol o alguien recrea la restricción, la aprobación del diálogo caduca. `RESET ROLE` sincroniza el esquema visible en JDBC.
- La prueba real de PostgreSQL 16.9 cambió el destino a una tabla con nombre entre comillas y verificó `CASCADE`, el SQL exportado y la visibilidad de los botones al 200 %. [Matriz de pruebas](docs/TEST_MATRIX.md#019161--relaciones-postgresql-entre-esquemas)
- Pasaron la batería Windows, la regresión SQL Server LocalDB y la actualización local desde 0.19.160. Los cinco paquetes conservan el JAR verificado. Quedan el arranque gráfico de Linux y macOS y las firmas de la última etapa. [Informe de paquetes](dist/publication-report.json)

## 0.19.160 · Edición visual de relaciones de SQL Server

- **Modificar relación** carga las columnas de la tabla referenciada en su esquema real. El usuario puede cambiar ese destino dentro del mismo catálogo. Puede elegir `SET DEFAULT` en SQL Server.
- La revisión comprueba catálogo, esquema, definición, sesión y usuario. Un único lote transaccional aplica el cambio y conserva la restricción original si falla. La aplicación espera la respuesta JDBC completa antes de anunciar el resultado.
- Se comprobaron un bloqueo con un límite menor al predeterminado, un cambio de definición posterior a la generación de SQL, transacciones implícitas y la ejecución con un usuario de catálogo frente a un usuario con permisos de modificación y referencia. La auditoría conserva el destino y el resultado sin almacenar SQL ni credenciales. [Matriz de pruebas](docs/TEST_MATRIX.md#019160--edición-visual-de-relaciones-de-sql-server)
- La batería de Windows y las pruebas gráficas con LocalDB y PostgreSQL pasaron. Se verificaron los cinco paquetes, el manifiesto y la actualización local de Windows desde 0.19.159. Pendientes de este corte: arranque gráfico en Linux y macOS, ensayo con SQL Server de servidor y firma pública en la última etapa. [Informe de paquetes](dist/publication-report.json)

## 0.19.159 · Esquemas de SQL Server en herramientas visuales

- El Explorador abre el diagrama con el esquema de la tabla seleccionada. Al entrar por la base, el diseñador o el constructor visual, se puede elegir un esquema visible del catálogo.
- Los nombres de tablas y claves se resuelven por base y esquema. El constructor genera referencias de tres partes. Si una relación apunta a otro esquema, el diagrama ofrece abrir la estructura de ese destino aunque haya una tabla homónima en el lienzo.
- Crear tablas, agregar relaciones y eliminar restricciones desde el diseñador usa el catálogo elegido. Se comprueba la transacción antes de enviar cambios, se recupera el catálogo de la sesión y el SQL generado desde el diseñador conserva el vínculo al destino cuando se abre en el editor.
- Los diagramas anteriores que guardaban solo el catálogo se abren con las tablas del esquema elegido. Los archivos con un esquema explícito conservan ese vínculo al reabrirse.
- El candidato local pasó las pruebas del diseñador y del constructor con LocalDB, la regresión gráfica PostgreSQL y la actualización de Windows desde 0.19.158. Los cinco paquetes con nombres fijos contienen el JAR verificado. Quedan el arranque gráfico del candidato en Linux y macOS, la validación con un servidor SQL Server y roles restringidos y las firmas en la etapa final. [Matriz de pruebas](docs/TEST_MATRIX.md#019159--esquemas-de-sql-server-en-herramientas-visuales) · [Informe de paquetes](dist/publication-report.json)

## 0.19.158 · Navegación por relaciones en diagramas ER

- El menú de una relación permite enfocar la tabla hija o la columna referenciada. Cuando la tabla referenciada del mismo esquema está fuera del lienzo, AdisDB la añade y la enfoca.
- Si el catálogo proporciona el esquema de la tabla referenciada, el menú puede abrir su estructura sin confundirla con una tabla homónima. El catálogo visual de SQL Server aún necesita distinguir los esquemas de ambos extremos para ofrecer esa navegación.
- Al modificar una clave foránea en PostgreSQL, el tiempo de espera por bloqueo se limita a cinco segundos por intento de adquirir un bloqueo, respetando límites de sesión más bajos. Ante la espera agotada, el diálogo informa que la restricción anterior se conservó y la sesión recupera su configuración.
- El JAR 0.19.158 pasó la navegación por teclado con H2 y abrió las columnas de la tabla correcta con PostgreSQL 16.9 ante dos tablas homónimas. La prueba de bloqueo conservó la restricción y los valores de sesión. [Matriz de pruebas](docs/TEST_MATRIX.md#019158--navegación-por-relaciones-en-diagramas-er)
- Los cinco paquetes contienen las mismas 1.229 entradas del JAR probado. Windows arrancó y pasó la actualización local desde 0.19.157. Git rastrea los 18 archivos de distribución. Quedan los ensayos gráficos nativos de Linux y macOS. [Informe de paquetes](dist/publication-report.json)

## 0.19.157 · Edición visual de claves foráneas PostgreSQL

- El diagrama ER permite editar claves foráneas estándar cuando ambas tablas están en el esquema del diagrama. Se muestra el destino y el SQL, se coteja la definición antes de pedir aprobación y se vuelve a comprobar dentro de la transacción que aplica el cambio.
- La aprobación se usa una vez y caduca si cambia la base activa, el esquema, la conexión física o el estado de la transacción. PostgreSQL valida las filas existentes y conserva la clave anterior si rechaza el reemplazo.
- Se mantienen para edición SQL las restricciones diferibles, heredadas, con validación pendiente, comentarios u otras opciones que el editor visual no representa. Las claves de otros esquemas siguen visibles en el catálogo; su edición visual queda pendiente.
- Las pruebas de Windows usaron PostgreSQL 16.9 con TLS local y datos desechables. [Matriz de pruebas](docs/TEST_MATRIX.md#019157--edición-visual-de-claves-foráneas-postgresql)
- La batería de Windows y la actualización local desde 0.19.156 pasaron. Los cinco paquetes de Windows, Linux y macOS contienen las mismas 1.229 entradas que el JAR probado. Git rastrea los 18 archivos de distribución. La matriz gráfica local pasó en Windows. Queda ejecutarla en Linux y macOS. [Informe de paquetes](dist/publication-report.json)

## 0.19.156 · Exportación ER en segundo plano

- El diseñador captura la distribución, las columnas, los colores y los conectores al iniciar la exportación. Un trabajo en segundo plano crea la imagen y escribe PNG, JPG o PDF. El área visible utiliza las mismas coordenadas del diagrama.
- Se puede cancelar mientras se procesa el archivo. AdisDB escribe primero en un temporal junto al destino y reemplaza el archivo anterior después de completar la codificación. Cuando el sistema de archivos carece de reemplazo atómico, permite guardar en un nombre nuevo y conserva un archivo existente.
- Las pruebas con H2 incluyeron un diagrama de 5.000 tablas y 2.500 relaciones, recorte del área visible, offsets del PDF y conservación del archivo anterior ante error o cancelación. [Matriz de pruebas](docs/TEST_MATRIX.md#019156--exportación-er-en-segundo-plano)
- La batería de Windows y la actualización local desde 0.19.155 pasaron. Los cinco paquetes del actualizador contienen las mismas 1.225 entradas que el JAR probado, y Git rastrea los 18 archivos de distribución. Quedan los recorridos gráficos nativos en Linux y macOS para este corte. [Informe de paquetes](dist/publication-report.json)

## 0.19.155 · Distribución de diagramas y catálogo PostgreSQL

- La distribución automática calcula las filas a partir del área y las dimensiones de las tarjetas. Conserva su tamaño y mantiene el orden de colocación sin superponerlas.
- En PostgreSQL, el diseñador y el constructor visual resuelven el esquema en segundo plano. El recorrido gráfico en Windows abrió el esquema explícito del explorador y el esquema activo del editor, y comprobó que la conexión conservaba su contexto.
- El catálogo PostgreSQL vincula cada posición de una clave compuesta con la misma posición de su referencia y conserva el esquema destino. Se verificaron restricciones homónimas, referencias entre esquemas y acciones referenciales con PostgreSQL 16.9. [Matriz de pruebas](docs/TEST_MATRIX.md#019155--distribución-de-diagramas-y-catálogo-postgresql)
- Pasaron la batería de Windows y la actualización local de 0.19.154 a 0.19.155. Los 18 archivos de distribución están rastreados en Git. Los cinco paquetes del actualizador conservan las mismas 1.215 entradas que el JAR probado. Quedan el arranque y el recorrido gráfico nativos de este corte en Linux y macOS. [Informe de paquetes](dist/publication-report.json)

## 0.19.154 · Edición visual de diagramas

- La barra del diseñador ER y del constructor visual de consultas se reorganiza según el ancho. La exportación ofrece un botón de PNG y un menú separado con JPG, PDF y PNG del área visible.
- En el diagrama, se pueden deshacer y rehacer los cambios de posición, tamaño y color. El historial es local al diagrama y se reinicia al reemplazar la distribución o quitar una tarjeta. Alt y las flechas mueven la tarjeta con el foco en sus columnas. Mayús + F10 abre las opciones de la columna.
- Los conectores usan la posición real de las filas en la lista. El tipo y la indicación de valor predeterminado se actualizan al recargar el catálogo sin mover las tarjetas. [Matriz de pruebas](docs/TEST_MATRIX.md#019154--edición-visual-de-diagramas)
- Pasó la batería de Windows y la actualización local de 0.19.153 a 0.19.154. Los seis paquetes y sus manifiestos usan los nombres fijos del repositorio. Se verificaron los SHA-256 y la coincidencia de las 1.215 entradas del JAR en los cinco paquetes del actualizador. Quedan el arranque y el recorrido gráfico nativos de este corte en Linux y macOS. [Informe de paquetes](dist/publication-report.json)

## 0.19.153 · Disparadores SQLite y ensayos de restauración

- SQLite escribe los disparadores de las tablas y vistas seleccionadas al final del respaldo, después de las filas y las vistas. El importador mantiene unido el cuerpo `BEGIN … END`, incluso con `CASE`, comentarios y punto y coma dentro de literales.
- `backup rehearse` comprueba el manifiesto, verifica los bytes del SQL y ensaya la restauración portátil en H2 en memoria o en un archivo SQLite temporal. Informa tablas, vistas, conteo declarado y observado, y verifica claves foráneas de SQLite.
- Las pruebas usan bases desechables. Quedan los ensayos automatizados en motores de servidor y la recuperación a un instante. [Matriz de pruebas](docs/TEST_MATRIX.md#019153--disparadores-sqlite-y-ensayos-de-restauración)
- Pasaron la batería de Windows, el arranque del runtime incluido y la actualización local de 0.19.152 a 0.19.153. Se verificaron los seis paquetes con nombres fijos, los SHA-256 y los 18 archivos rastreados de distribución. Los cinco paquetes del actualizador contienen las mismas 1.209 entradas del JAR probado. Quedan por ejecutar el arranque y las pruebas gráficas de este corte en Linux y macOS. [Informe de paquetes](dist/publication-report.json)

## 0.19.152 · Respaldos estructurales H2

- El escritor conserva claves foráneas simples y compuestas, referencias a restricciones únicas y acciones de actualización y borrado. La definición `UNIQUE` conserva el tratamiento explícito de nulos que publica H2.
- Las relaciones se crean después de cargar las filas. Si el respaldo incluye reemplazo, H2 valida como grupo las tablas seleccionadas y rechaza eliminarlas cuando una tabla externa las referencia. Los respaldos con estructura dejan intacto el ajuste global de integridad referencial.
- Se probó el respaldo y la restauración en H2 2.4.240 con una base de origen y otra de destino desechables. Pasaron las referencias cíclicas, la protección de una tabla externa, las cascadas y el rechazo de huérfanos. Los respaldos anteriores requieren regenerarse para recuperar claves omitidas. [Matriz de pruebas](docs/TEST_MATRIX.md)
- Pasaron la batería de Windows y la transición del paquete 0.19.151 al 0.19.152. Los seis paquetes quedaron con nombres fijos y sus SHA-256 en los 18 archivos de distribución rastreados por Git. Los cinco paquetes del actualizador contienen las mismas 1.204 entradas del JAR probado. Quedan el arranque y las pruebas gráficas nativas de este corte en Linux y macOS. [Informe de paquetes](dist/publication-report.json)

## 0.19.151 · Apertura y navegación en diagramas ER extensos

- El diseñador valida la distribución antes de reemplazar el diagrama abierto. En un archivo grande prepara las tarjetas por lotes y mantiene el diagrama anterior visible hasta completar la carga.
- Se conservan posiciones, tamaños, colores y cuadrícula, incluidas las tarjetas fuera del antiguo límite de coordenadas. Las relaciones se leen una vez por apertura y el progreso de una lectura anterior queda aislado.
- Desde la lista de tablas, Enter y doble clic desplazan el lienzo a la tarjeta. La zona visible se puede exportar como PNG. Si la imagen supera los límites de tamaño, se reduce proporcionalmente.
- En Windows, un diagrama H2 de 1.002 tablas y 501 claves foráneas recuperó sus propiedades y procesó eventos de interfaz durante la carga. La batería de Windows y la actualización local de 0.19.150 a 0.19.151 pasaron. Los seis paquetes y sus manifiestos quedaron con nombres fijos en los 18 archivos de distribución rastreados por Git. Quedan las pruebas gráficas nativas de Linux y macOS. [Matriz de pruebas](docs/TEST_MATRIX.md) · [Informe de paquetes](dist/publication-report.json)

## 0.19.150 · Consultas con menos espacio y escalado

- Si falta ancho, el menú principal sale de la barra de título y usa las filas necesarias. Las acciones de consulta se reorganizan sin desplazamiento horizontal y conservan agrupados el selector de base, el límite de filas y las opciones de transacción con sus controles respectivos.
- El paginador mantiene cada etiqueta junto a su control y Diagnóstico se puede enfocar y abrir con el teclado. El divisor de consultas reserva espacio para la cuadrícula al crecer las barras.
- En Windows pasaron cuatro recorridos con H2 desechable. Se comprobó que el menú, las acciones y el paginador permanecen visibles entre 1024 y 1500 píxeles y que la cuadrícula conserva al menos dos filas en esos escenarios. La prueba de componentes cubre cuatro escalas de FlatLaf y se incorporó a la matriz de escritorio. [Matriz de pruebas](docs/TEST_MATRIX.md)
- Pasaron la batería completa de Windows y la prueba de transición 0.19.149 → 0.19.150. Los seis paquetes y sus manifiestos están en los 18 archivos de distribución rastreados por Git. Los cinco paquetes del actualizador contienen las mismas 1 201 entradas del JAR probado. [Informe de paquetes](dist/publication-report.json) · [Registro](build/qa-workbench-019150/package-check.log)
- Pendientes de experiencia visual y modelado: recorridos gráficos en Linux y macOS, recorrido con alta densidad y distintas alturas de ventana, y escenarios de edición y lectura de diagramas complejos. [Evaluación](ADISDB_EXCELLENCE_SCORECARD.md)

## 0.19.149 · Espacio de trabajo y apariencia

- El explorador y el área de trabajo quedan en paneles delimitados. Los encabezados, iconos de pestaña y estados de selección distinguen el área de edición de las herramientas.
- El editor SQL puede seguir el tema de la aplicación o usar claro u oscuro por separado. La paleta se aplica al texto, la selección y los números de línea sin cerrar el editor.
- El menú fijo **Más acciones** agrupa acciones secundarias de la consulta. La barra inferior muestra la posición del cursor y la cuadrícula ajusta sus controles al ancho disponible.
- Pasaron la batería en Windows, las pruebas gráficas en tres anchos y la transición 0.19.148 → 0.19.149 con los ZIP reales. Se generaron los seis paquetes locales con SHA-256 y sus manifiestos. Los 18 archivos de escritorio usan nombres fijos y están rastreados por Git. Queda verificar el arranque nativo y la interfaz en Linux y macOS. [Informe de paquetes](dist/publication-report.json) · [Registro](build/qa-workbench-019149/package-check.log)
- La restauración protegida desde la CLI, la sincronización selectiva y la resolución semántica del editor siguen abiertas. [Evaluación](ADISDB_EXCELLENCE_SCORECARD.md) · [Matriz de pruebas](docs/TEST_MATRIX.md)

## 0.19.148 · Respaldos SQL por CLI

- `backup create` reutiliza el motor de respaldos del programador. Abre una sesión de lectura dedicada, selecciona el contexto solicitado y conserva la misma conexión física durante la lectura. Publica el SQL y su manifiesto juntos en un directorio nuevo.
- `backup verify` devuelve JSON y un código de salida utilizable en automatizaciones. Funciona con respaldos que contienen el manifiesto de AdisDB, incluidos los del programador.
- En H2 y SQLite se comprobó la restauración de texto Unicode, binarios y una restricción `CHECK`. PostgreSQL 16.9 y MariaDB 10.4.32 restauraron dos tablas relacionadas y rechazaron referencias huérfanas. También se verificaron el rechazo de un archivo alterado y la preservación del respaldo cuando la carpeta ya existe. [Matriz de pruebas](docs/TEST_MATRIX.md) · [Uso desde la CLI](README.md#respaldos-desde-la-cli)
- Se generaron los seis paquetes locales, se verificaron los SHA-256 y se comprobó que los cinco paquetes del actualizador contienen las mismas 1 197 entradas del JAR probado. En Windows se ensayaron el arranque, la transición 0.19.147 → 0.19.148 y los códigos de salida de la CLI con un respaldo íntegro y uno alterado. Queda el arranque nativo de esta revisión en Linux y macOS. [Informe de paquetes](dist/publication-report.json) · [Registro de pruebas](build/qa-backup-cli-019148/package-check.log)

## 0.19.147 · Confiabilidad de la entrega

**Referencia del 6 de diciembre de 2026.** La 0.19.147 se compiló localmente sobre `36230932dd214c992ce0856fdedae15707290388`. En esa revisión del canal, `main/dist` ofrecía **0.19.146** y GitHub Releases identificaba **0.19.140**. La matriz 0.19.146 aprobó las cinco combinaciones de escritorio y cuatro laboratorios de servidor. El laboratorio MySQL se detuvo al buscar un controlador que ya estaba incluido. [Matriz remota 0.19.146](https://github.com/alexo8ec/IDE_Bases/actions/runs/47725573766) · [GitHub Releases](https://github.com/alexo8ec/IDE_Bases/releases/tag/adisdb-stable)

- La revisión de copia múltiple compara definiciones de origen y destino, relaciones y contexto JDBC antes de escribir. La ejecución mantiene las sesiones físicas y rechaza continuar con un alcance distinto. H2 y MariaDB verificaron los rechazos tras cambios de columnas y la copia repetida con una clave foránea compuesta.
- El laboratorio MySQL localiza el controlador empaquetado. MySQL Community 8.4.13 reanudó 352 filas tras un cierre abrupto, conservó las 250 confirmadas y validó 301 relaciones. También pasaron la copia múltiple y los casos de `updated_at`. Oracle Free ya pasó el ensayo que fallaba con `ORA-08177` en 0.19.142, y SQL Server de servidor pasó la recuperación abrupta en CI 0.19.145. [Matriz remota 0.19.145](https://github.com/alexo8ec/IDE_Bases/actions/runs/47721670852)
- PostgreSQL 16.9 verificó restauración, reemplazo protegido, rechazo de permisos de escritura, reconexión y promoción TLS en un entorno desechable. SQL Server LocalDB repitió la pérdida abrupta del proceso contra el JAR 0.19.147.
- El actualizador valida firmas Ed25519 de canales administrados con una clave pública preaprovisionada. Las pruebas prueban caducidad y retrocesos con claves efímeras. Para el canal público quedan la raíz de confianza, la rotación y la firma de paquetes. [Autenticidad del manifiesto](docs/signing.md#autenticidad-del-manifiesto)
- [Dictamen y pendientes de la entrega](docs/CIERRE-ENTREGA-0.19.147.md) · [Matriz de pruebas](docs/TEST_MATRIX.md) · [Paridad profesional](docs/PROFESSIONAL_PARITY_MATRIX.md)

## 0.19.146 · Acabado visual de escritorio

- Los temas claro y oscuro separan el explorador, el área de trabajo, el editor y los resultados mediante una paleta fría y acentos índigo. Los controles, las pestañas y los estados de selección comparten criterios de contraste.
- La barra de consultas permite desplazar las acciones que exceden el ancho disponible. El botón **Ejecutar** mantiene el acento en reposo y al pasar el puntero. El editor distingue la línea activa en la numeración y mejora el contraste de la sintaxis.
- En Windows se revisaron ambos temas con consultas H2 desechables. Se comprobó el acceso al último control de la barra en una ventana de 1600 píxeles y se midió el contraste de la sintaxis y los estados de los botones. [Matriz de pruebas](docs/TEST_MATRIX.md)
- Pasó la batería completa de Windows. Las dos vistas capturadas con el JAR de la batería usan preferencias aisladas, un perfil sintético y resultados H2 de prueba.
- Se prepararon los paquetes de Windows, Linux x64 y ARM64 y macOS Intel y Apple Silicon. Se verificaron los seis SHA-256 y los 18 archivos de distribución con nombres fijos. El ZIP arrancó en Windows y sus 1 194 entradas coinciden con el JAR de la batería. [Reporte de artefactos](dist/publication-report.json)

## 0.19.145 · Copia de una o varias tablas con claves foráneas

- **Copiar tablas a otra base…** permite marcar tablas independientes o relacionadas y revisar las tablas padre que se añaden al alcance. Se muestran las tablas nuevas, las existentes y las claves foráneas que se crearán. La copia individual ofrece la opción de incluir las tablas padre.
- Se conservan los nombres de origen. Si la tabla existe, la copia añade filas faltantes cuando la clave primaria coincide y preserva los valores que ya están en el destino. Las relaciones equivalentes se reutilizan. Las faltantes se añaden cuando el destino puede aplicarlas y valida las filas.
- SQLite puede crear claves foráneas en tablas nuevas. Añadir una clave a una tabla SQLite ya existente requiere reconstruirla. En MySQL y MariaDB las tablas existentes que reciben filas deben usar InnoDB.
- MariaDB 10.4.32 verificó una selección múltiple con clave compuesta, la incorporación de un padre nuevo para una hija existente, la conservación de `ON UPDATE` y la limpieza de tablas y filas nuevas al fallar una restricción. Una segunda copia conservó filas y relaciones. [Matriz de pruebas](docs/TEST_MATRIX.md)
- Pasó la batería completa de Windows. La prueba gráfica marcó dos de tres tablas, aprobó el plan y confirmó que la tabla sin marcar quedó fuera de la copia. [Matriz de pruebas](docs/TEST_MATRIX.md)
- El candidato dejó en `dist` los paquetes de Windows x64, Linux x64 y ARM64 y macOS Intel y Apple Silicon, con el manifiesto de actualización y las sumas SHA-256. El ZIP estable arrancó en Windows y sus 1 192 entradas de aplicación coinciden con el JAR de las pruebas. Los 18 archivos usan nombres fijos de Git. El candidato y sus verificaciones siguen locales. [Manifiesto de actualización](dist/update-manifest.json)

## 0.19.144 · Revisión y reemplazo en la copia de tablas

- **Copiar tabla a otra base** conserva las opciones revisadas y comprueba las sesiones, las columnas visibles del origen y la definición visible de destino. Reemplazar requiere escribir el nombre calificado. Los cambios detectados invalidan la revisión y el resultado queda registrado en la auditoría local cuando está habilitada.
- PostgreSQL bloquea la tabla de destino sin esperar y efectúa ambos cambios de nombre dentro de una transacción. Si el reemplazo falla y el motor revierte la transacción, el destino conserva la tabla original. La copia informa por separado cuando quedan recursos pendientes de recuperación.
- La prueba nativa de PostgreSQL 16.9 comprobó el bloqueo, la reversión por una vista dependiente, el rechazo de una copia sobre sí misma con perfiles alternativos y el reemplazo con un nombre de 63 caracteres. En una ventana de Windows con H2 se verificó el resumen de opciones, el bloqueo por un nombre incorrecto y el reemplazo con el nombre exacto. [Matriz de pruebas](docs/TEST_MATRIX.md)
- Pasó la batería completa de Windows con Java 17. Con SQL Server LocalDB 17.0.4025.3 se repitió el cierre del ejecutor tras el primer commit. La base temporal conservó 250 filas, recuperó 352 al reanudar y verificó 301 relaciones compuestas. La repetición en SQL Server de servidor y la reanudación en Oracle Free quedan pendientes de ejecutar en CI cuando se integre el candidato.
- Se generaron el instalador y el ZIP de Windows x64, los DEB de Linux x64 y ARM64 y los ZIP de macOS Intel y Apple Silicon. Se comprobaron los seis SHA-256 y el manifiesto de actualización. El ZIP estable arrancó en Windows y las 1 189 entradas del JAR coinciden con las del compilado probado. Los 18 archivos de distribución usan nombres fijos, están rastreados y quedan fuera de gitignore. El candidato queda local y el arranque de esta versión en Linux y macOS queda pendiente. [Manifiesto de actualización](dist/update-manifest.json) · [Reporte de artefactos](dist/publication-report.json)

## 0.19.143 · Confiabilidad, comparación reutilizable y editor SQL

- Oracle usa un bloqueo de tabla por lote durante las comprobaciones de claves y las inserciones. La revisión 0.19.142 falló con `ORA-08177` en Oracle Free. La corrección requiere repetir ese laboratorio nativo. La misma matriz aprobó la reanudación en SQL Server de servidor y el arranque en las cinco combinaciones de escritorio. [Matriz 0.19.142](https://github.com/alexo8ec/IDE_Bases/actions/runs/47710100407)
- En MySQL Community 8.4.13 y SQL Server LocalDB 17.0.4025.3 se terminó el ejecutor después del primer commit. Cada destino conservó 250 filas, reanudó otras 352 y verificó 301 relaciones de clave compuesta. La verificación del mismo cierre en SQL Server de servidor queda en CI. [Matriz de pruebas](docs/TEST_MATRIX.md)
- **Comparación → Comparar tablas o consultas…** acepta tablas y consultas SELECT en conexiones separadas, con claves explícitas y una muestra de valores por columna. Guarda la receta JSON y vuelve a abrirla en el diálogo o en **Tareas programadas → Programar comparación…**. El informe deja fuera las claves y valores salvo que se activen en la receta.
- La CLI admite `--cli compare <receta.json>` y carga los perfiles guardados por su identificador. Las contraseñas se reciben por `ADISDB_COMPARE_SOURCE_PASSWORD` y `ADISDB_COMPARE_TARGET_PASSWORD`. Las claves SSH opcionales usan el sufijo `_SSH_SECRET`. El código de salida 4 indica una comparación parcial, 1 un error y 0 una comparación completa.
- **Proyecto SQL → Símbolos SQL…** muestra definiciones y referencias de tablas y vistas, con navegación al archivo o al catálogo activo. El renombrado entre archivos exige una definición única y referencias calificadas con esquema. Presenta antes y después por archivo, verifica sus hashes y modifica los SQL locales al confirmar. **Firma de función…** consulta los metadatos JDBC y distingue las coincidencias exactas para tipos inferidos.
- La batería de Windows y las comprobaciones dirigidas del JAR definitivo pasaron. El ZIP estable arrancó como 0.19.143 en Windows. Se verificaron los paquetes Windows, Linux x64/ARM64 y macOS Intel/Apple Silicon, sus archivos SHA-256 y el manifiesto. Los 18 archivos de distribución quedaron rastreados y fuera de gitignore. [Manifiesto local](dist/update-manifest.json)

## 0.19.142 · Menos consultas en la copia reanudable

- PostgreSQL y H2 agrupan hasta 50 claves por consulta durante la copia y la verificación. El lote de escritura sigue confirmando hasta 250 filas. Los tipos de tamaño variable grande y los demás destinos mantienen la búsqueda individual.
- PostgreSQL 16.9 con JDBC 42.7.14 verificó 7 002 filas de origen y 3 501 relaciones por clave compuesta. Conservó una fila que ya difería en el destino y detectó una adicional. Con 1 ms de espera añadida por consulta, la 0.19.141 ejecutó 14 004 búsquedas en 31,5 s y la 0.19.142 ejecutó 284 en 3,5 s. [Matriz de pruebas](docs/TEST_MATRIX.md)
- El programador se ensayó con dos procesos en H2. El primero terminó tras confirmar 250 filas y antes de registrar la confirmación. Al reabrir, el programador exigió una nueva revisión, recuperó el registro y completó las 352 filas restantes. Permanecieron 301 relaciones compuestas válidas. El mismo ensayo en PostgreSQL conservó las 250 filas confirmadas, incorporó 1 252 más tras la revisión y verificó 751 relaciones. [Prueba](tests/com/nexodb/db/ScheduledTaskProcessLockTest.java)
- La versión 0.19.142 pasó la batería de Windows y arrancó desde el ZIP estable. Las cinco variantes de escritorio y el instalador de Windows pasaron la verificación de paquetes y SHA-256. Queda el arranque nativo del candidato en Linux y macOS. [Manifiesto local](dist/update-manifest.json)

## 0.19.141 · Reanudación por lotes en SQLite, SQL Server y Oracle

- SQLite comprueba que el origen y el destino sean archivos distintos y activa las claves foráneas antes de abrir la transacción de destino. SQL Server comprueba el catálogo seleccionado y consulta las relaciones de las tablas `dbo`. Oracle revisa el propietario, las restricciones deshabilitadas y las identidades mapeadas que solo permiten generación automática.
- SQLite 3.51.0 y SQL Server LocalDB 17.0.4025.3 recuperaron 602 filas en cada sentido con una referencia compuesta. Conservaron las 250 primeras filas confirmadas y recuperaron las restantes tras abrir sesiones nuevas. La prueba hacia SQL Server conservó los valores `IDENTITY`, rechazó una clave foránea deshabilitada y detectó una fila sin padre.
- El caso de Oracle Free 23.5 queda incorporado a la matriz Docker de CI. Comprueba una identidad `BY DEFAULT`, el rechazo de una clave foránea deshabilitada y la reanudación de una copia con clave compuesta. Su ejecución nativa queda pendiente. [Matriz de pruebas](docs/TEST_MATRIX.md)
- Pasó la batería de Windows y arrancó el ZIP estable como 0.19.141. Los cinco paquetes de escritorio y el instalador de Windows pasaron las comprobaciones de formato, arquitectura y SHA-256. Los 18 archivos del candidato quedaron listos en `dist`.

## 0.19.140 · Copias incompletas y escrituras concurrentes

- Si la verificación final encuentra filas faltantes, el registro queda en `INCOMPLETE` y mantiene el total de escrituras confirmadas. Una tarea programada en ese estado conserva el informe y queda en revisión. Al aprobarla de nuevo, comprueba las claves y repone lo que falta. Las filas modificadas por otra sesión se registran como distintas y las adicionales se conservan.
- El ensayo inicial entre PostgreSQL 16.9 y MySQL Community 8.4.13 reprodujo el problema con 50 002 filas. Otra conexión modificó una fila, borró otra e insertó una adicional entre lotes. La 0.19.139 detectó las tres diferencias y registró la copia como completa. `RelatedTransferCheckpointTest` comprueba el estado incompleto y la conservación del avance después de reanudar en H2. [Matriz de pruebas](docs/TEST_MATRIX.md)
- La repetición marcó la copia como incompleta, repuso una fila al reanudar y conservó las otras dos escrituras concurrentes. Validó 25 001 relaciones. El ensayo tardó 179 segundos en Windows con ambas bases locales. En otra tarea, MySQL redirigió una clave durante el INSERT. El programador detectó la ausencia en la verificación final, pausó la tarea y solo reanudó tras aprobarla de nuevo. La recuperación manual en ambos sentidos y la recuperación programada PostgreSQL → MySQL también pasaron.
- Los informes existentes que indican `COMPLETE` y conservan un conteo de filas faltantes siguen siendo reanudables. Una regresión H2 comprobó que el avance anterior se conserva en ese caso.
- Pasó la batería de Windows. El JAR del ZIP estable coincide con el que aprobó la regresión de registros anteriores. El paquete arrancó como 0.19.140 en Windows. También se validaron las arquitecturas, el contenido y las sumas SHA-256 de los paquetes de Linux y macOS. Los 18 archivos del candidato quedaron preparados en `dist`. [Manifiesto local](dist/update-manifest.json)

## 0.19.139 · Recuperación de migraciones programadas

- En **Migrar tablas relacionadas**, elige **Copiar por lotes y reanudar**, guarda la receta y ábrela desde **Tareas programadas → Migración de tablas**. El programador revisa el perfil, la huella del archivo y las relaciones del destino. Guarda el registro de avance antes de escribir.
- Si la ejecución se interrumpe después de confirmar filas, la tarea conserva el registro y queda pausada para revisión. Al aprobarla de nuevo, vuelve a comprobar el destino por clave primaria. El informe registra los conteos y la ruta del avance. [Matriz de pruebas](docs/TEST_MATRIX.md)
- PostgreSQL 16.9 y MariaDB 12.3.3 completaron una copia interrumpida en ambas direcciones con 602 filas y 301 relaciones por destino. Una tarea PostgreSQL → MariaDB quedó pausada tras fallar la copia de la tabla hija. Al reabrir el programador y aprobar la tarea, se restauraron las 301 filas hijas sin duplicar las filas padre ya confirmadas.
- La batería completa de Windows pasó con Java 17. El commit `62473b9` completó la publicación estable después de aprobar la matriz de escritorio y los laboratorios nativos. [Publicación 0.19.139](https://github.com/alexo8ec/IDE_Bases/actions/runs/47703400077)

## 0.19.138 · Fase 3 validada y reanudación de migraciones

- Los cinco laboratorios Docker pasaron sobre `37335ac`. PostgreSQL 16.4 abrió con el controlador fijado y completó la migración y la compensación. Oracle Free 23.5 recuperó la huella inicial y restauró Unicode, RAW(16), el valor predeterminado y la clave primaria en otro contenedor. [Laboratorios y evidencia](docs/REAL_ENGINE_LABS.md)
- Pasó la matriz de escritorio para Windows x64, Linux x64 y ARM64 y macOS Intel y Apple Silicon. El commit de publicación `1f97b42` contiene los paquetes, el instalador Windows y los manifiestos con nombres fijos en `dist`. [Commit de publicación](https://github.com/alexo8ec/IDE_Bases/commit/1f97b42e215d24b5acc58d635aa16aa3f2ff4718)
- La reanudación manual por lotes verificó en H2 un commit sin respuesta y recuperó la copia por clave primaria. Las pruebas entre motores y la conexión con el programador quedan en la fase 4. [Matriz de pruebas](docs/TEST_MATRIX.md)

## 0.19.137 · destino verificado para tareas programadas

- La revisión de la tarea y el ejecutor comprueban el destino en la conexión dedicada. H2 selecciona el esquema indicado, PostgreSQL exige la base que abrió el perfil y SQLite valida `main` o la ruta del archivo abierto. Los reportes consultan el contexto comprobado. Si falla la comprobación, el script se bloquea antes de registrar que inició una escritura.
- Las tareas leen el SQL con el dialecto de la conexión. MySQL y MariaDB mantienen la reasignación de bases de un volcado. Los demás motores ejecutan las referencias explícitas tal como aparecen en el archivo.
- En Windows, H2 verificó escritura y reportes con dos esquemas que tienen una tabla del mismo nombre. SQLite verificó `main`, la ruta compatible y el rechazo de otro nombre. PostgreSQL 16.9 con JDBC 42.7.14 y TLS verificó referencias a otro esquema de la base actual, un bloque con comillas de dólar y el rechazo de otra base. MariaDB 12.3.3 con JDBC 4.0.0 verificó la escritura en el destino elegido y que la base de origen quedó intacta. [Matriz de pruebas](docs/TEST_MATRIX.md)
- Pasó la batería completa de Windows con Java 17. El compilado local está en `build/qa-destinos-019137/nexodb-studio.jar` y su CLI informó 0.19.137. Los componentes del programador ensayados en los laboratorios coinciden byte por byte con el JAR final. El registro general está en `build/qa-destinos-019137-tests.log`.

## 0.19.136 · candidato de desarrollo de tareas programadas

- Antes de ejecutar un script SQL o una migración que escribe, el programador registra que el resultado está pendiente y desactiva la tarea en disco. Si el ejecutor termina o pierde la respuesta antes de confirmar el resultado, requiere revisar la base y guardar de nuevo la tarea. Ejecutar ahora y Activar respetan el bloqueo. Los respaldos, reportes y comparaciones conservan el reintento tras el cierre.
- El programador actualiza un registro por vez bajo el bloqueo compartido con el ejecutor externo. Una instancia con una copia anterior del listado puede guardar otra tarea sin borrar el estado de una escritura en revisión.
- En H2 con datos desechables, el ejecutor terminó justo después de un commit real. Tras reiniciar, la fila seguía presente una sola vez y la tarea rechazaba el reintento automático y manual. Se comprobó que una revisión posterior permite ejecutar un plan nuevo. La misma interrupción se ensayó en PostgreSQL 16.9 con JDBC 42.7.14 y TLS verificado en Windows, con la fila confirmada una sola vez y el bloqueo conservado tras reiniciar.
- La batería completa de Windows pasó antes del cambio de número de versión. El JAR final 0.19.136 coincide en 1 136 entradas con el de la batería y difiere solo en el manifiesto, la versión y el historial. Pasaron de nuevo las pruebas de tareas, versionado y arranque CLI. El compilado de desarrollo está en `build/qa-tareas-019136/nexodb-studio.jar`. [Matriz de pruebas](docs/TEST_MATRIX.md)

## 0.19.135 · candidato local del 5 de diciembre de 2026

- La entrega local de escritorio actualiza los nombres fijos de `dist` para Windows x64, Linux x64 y ARM64, y macOS Intel y Apple Silicon. Sus manifiestos STABLE incluyen las novedades, los tamaños y las sumas SHA-256. Los 18 archivos de esta entrega están rastreados por Git y quedan fuera de `.gitignore`. Los paquetes conservan los 1 137 archivos internos del JAR probado.
- `test.ps1` pasó en Windows con Java 17. El ZIP estable informó la versión 0.19.135 al arrancar con Java incluido. La verificación de Linux y macOS comprobó la arquitectura, los permisos y el contenido del paquete. Queda el arranque nativo en esos sistemas. La publicación remota sigue pendiente y las firmas quedan en la última etapa. [Reporte local de artefactos](dist/publication-report.json) · [Matriz de pruebas](docs/TEST_MATRIX.md)

## 0.19.135 · administración de usuarios y permisos

- Crear una cuenta, cambiar su contraseña, eliminarla o modificar permisos queda ligado a la sesión, la base y la transacción del listado revisado. Eliminar cuentas o modificar permisos exige escribir el destino. La operación mantiene la misma conexión física y respeta el modo de solo lectura.
- MySQL y MariaDB muestran los GRANT y REVOKE y vuelven a leer el estado del ámbito y la capacidad del operador antes de ejecutar. Si el motor aplicó solo parte de un lote, la interfaz indica cuántas sentencias completó. Si se pierde la conexión durante una escritura, requiere reconectar y comprobar el resultado. La auditoría omite SQL y contraseñas.
- H2 verificó el cambio de esquema y de transacción, la sesión de solo lectura, el resultado parcial y la redacción de contraseñas. MariaDB 12.3.3 con Connector/J 4.0.0 verificó en Windows la creación y eliminación revisadas, el cambio de catálogo y los permisos de un usuario de lectura. [Matriz de pruebas](docs/TEST_MATRIX.md)

## 0.19.134 · revisión de objetos almacenados

- Eliminar y renombrar desde el Explorador exigen escribir el destino exacto. Guardar en el editor vincula el borrador y la definición original a la sesión revisada. La revisión se usa una sola vez y la escritura se detiene si cambia el objeto, se reemplaza la conexión o cambia la transacción.
- SQL Server ejecuta las operaciones directas y consulta las definiciones en el catálogo del objeto. AdisDB conserva la base activa del editor en esos flujos, incluso si existe un objeto homónimo en esa base. [Alcance de OBJECT_DEFINITION](https://learn.microsoft.com/en-us/sql/t-sql/functions/object-definition-transact-sql?view=sql-server-ver17) · [Alcance de sp_rename](https://learn.microsoft.com/en-us/sql/relational-databases/system-stored-procedures/sp-rename-transact-sql?view=sql-server-ver17)
- La auditoría correlaciona el resultado de guardar, renombrar o eliminar con su aprobación. Un cambio ya aplicado se distingue de un estado incierto o de una restauración incompleta. Si falla la relectura después de guardar, el editor informa que el cambio se aplicó y pide volver a abrir el objeto.
- MySQL Community 8.4.13 y MariaDB 12.3.3 pasaron la prueba JDBC con dos bases temporales, vistas homónimas y un rol sin permiso de eliminación. SQL Server LocalDB 17.0.4025.3 validó el alcance de las sentencias con `sqlcmd`. Queda probar el flujo completo con el controlador JDBC de SQL Server.
- `test.ps1` pasó en Windows con Java 17 al repetir la batería. El primer intento agotó la espera al abrir el menú de relaciones. Los 1 134 archivos internos del JAR de prueba coinciden byte por byte con la compilación de la batería. Candidato en `build/qa-objetos-final-019134/nexodb-studio.jar` y registro en `build/qa-objetos-final-019134-tests.log`. [Matriz de pruebas](docs/TEST_MATRIX.md)
- Las firmas y la cadena de confianza quedan en la última etapa. [Hoja de ruta](ADISDB_MASTER_ROADMAP.md)

## 0.19.134 · protección de mantenimiento

- **Vaciar, truncar y eliminar una tabla** usan la misma revisión que las operaciones masivas. Se muestra la sentencia y se exige escribir el destino exacto. La revisión se consume una vez y se invalida al cambiar la sesión física, el catálogo, el esquema o la transacción.
- El mantenimiento mantiene la conexión física durante la revisión final y la escritura. Si no se puede confirmar el resultado de un commit, o falla el restablecimiento de la sesión, AdisDB registra el estado y exige reconectar. El registro correlaciona la autorización y su resultado sin incluir SQL, filas ni credenciales.
- H2 verificó los tres comandos, una tabla homónima en otro esquema y un commit real cuya respuesta se perdió. PostgreSQL 16.9 con JDBC 42.7.14 rechazó revisiones anteriores a una reconexión y una escritura bajo un rol con permiso de lectura. La prueba gráfica comprobó el diálogo de destino exacto. Pasó la batería completa `test.ps1` con Java 17. Compilado en `build/qa-mantenimiento-019134` y registro general en `build/qa-mantenimiento-019134-tests.log`. [Matriz de pruebas](docs/TEST_MATRIX.md)
- Se midieron 20 muestras por escenario en PostgreSQL nativo. El p95 fue 69,41 ms para 100 tablas, 152,40 ms para 500 y 699,62 ms para 10 000 filas verificadas. Esta primera línea base aporta evidencia parcial al criterio de rendimiento. [Mediciones](docs/PERFORMANCE_BENCHMARKS.md)

## 0.19.134 · comparación de datos

- Las tablas que alcanzan el límite de lectura quedan en estado **Parcial**, incluso si ya se observaron diferencias. El comparador deja de clasificar filas cuando una clave podría corresponder a otra fila que quedó fuera del límite. Las tablas parciales quedan fuera del script de sincronización.
- **Guardar informe…** genera un HTML con bases, cobertura y conteos. El archivo se escribe a partir del resultado revisado y excluye claves, valores de fila y SQL. Cambiar filtros, límites, mapeos u origen y destino invalida el resultado anterior.
- La regresión con H2 cubre claves desfasadas, un caso mixto con una tabla completa y otra parcial, 25 005 filas y la escritura del informe. Se compiló un candidato local separado en `build/qa-paridad-019134`. La batería `test.ps1` pasó en Windows con Java 17. Registro en `build/qa-paridad-019134-tests.log`. [Matriz de pruebas](docs/TEST_MATRIX.md) · [Comparativa de siete IDE](docs/COMPARATIVA_IDES_0.19.134.md)

## 0.19.134 · copia MySQL y MariaDB

- Copiar una tabla conserva `DATETIME`, `TIMESTAMP`, la precisión, `NULL`, `DEFAULT` y `ON UPDATE` en las definiciones temporales verificadas. La copia entre dos bases de la misma conexión usa una sesión auxiliar con la misma zona horaria cuando necesita separar lectura y escritura.
- Se reprodujo el fallo previo al insertar una fecha que el `DATETIME` original aceptaba y el `TIMESTAMP` reconstruido rechazaba. Un segundo caso reproduce `Invalid default value` con un valor predeterminado de fecha cero en modo estricto. Para copiar ese legado, AdisDB modifica el modo SQL solo en una sesión de destino desechable. [Reglas de MySQL para columnas temporales](https://dev.mysql.com/doc/refman/8.4/en/timestamp-initialization.html)
- El caso completo pasó en MySQL Community 8.4.13 con Connector/J 26.10.0 y en MariaDB 12.3.3 con JDBC 4.0.0. Se verificaron los microsegundos, el disparo de `ON UPDATE`, el dato con fecha cero, el instante de un `TIMESTAMP` en una sesión con zona `+05:00` y la conservación del modo SQL de la sesión de trabajo. Se usaron únicamente bases temporales. [Matriz de pruebas](docs/TEST_MATRIX.md)
- Los compilados BETA locales están en `build/adisdb-0.19.134/packages`. Se verificaron SHA-256, arquitectura y el mismo JAR en Windows x64, Linux x64 y ARM64, y macOS Intel y Apple Silicon. Windows arrancó desde el ZIP. Linux y macOS pasaron inspección de artefactos. El manifiesto de pruebas toma las novedades del changelog. La batería `test.ps1` y el verificador de escritorio terminaron con código 0 en Windows. Los registros están en `build/adisdb-0.19.134-full-tests.log` y `build/adisdb-0.19.134-native-tests.log`.

## Project Excellence · cuadrícula y bloqueo de promoción

- **Cuadrícula.** Habilitar la edición autoriza únicamente la tabla, el contexto y la sesión revisados. Guardar revisa las cantidades de actualizaciones, inserciones y eliminaciones. El guardado automático conserva una sola actualización de fila por operación. Un cambio de destino, reconexión o transición explícita de transacción invalida la autorización y la cuadrícula conserva el borrador.
- **Resultado de guardado.** Si falla la reversión, el servicio deja Auto-commit en el estado de la transacción y exige reconectar antes de ejecutar SQL o confirmar en esa sesión. Si la escritura se confirmó y falla el restablecimiento de la sesión, la interfaz distingue el resultado aplicado y pide reconectar. La auditoría local registra la revisión y el resultado sin guardar valores de fila ni SQL.
- **CLI de migraciones.** La promoción mantiene una conexión física desde la adquisición del bloqueo hasta la aplicación y la escritura del historial. Una pérdida de conexión detiene la operación porque el bloqueo pertenece a la sesión. El registro correlaciona cada intento y distingue un resultado incierto. La migración evita reactivar Auto-commit si su reversión no pudo comprobarse. [Bloqueos de sesión de PostgreSQL](https://www.postgresql.org/docs/16/explicit-locking.html#ADVISORY-LOCKS)
- **Pruebas dirigidas.** H2 y la interfaz de Windows conservaron el borrador tras perder la aprobación. H2 verificó que una reversión fallida no reactiva Auto-commit y que una escritura confirmada se distingue de un fallo posterior de sesión. PostgreSQL 16.9 con JDBC 42.7.14 rechazó una escritura sin permiso, preservó la fila y pasó la prueba de pérdida de bloqueo en staging desechable con TLS. La batería completa `test.ps1` y el verificador de escritorio terminaron con código 0. Registros en `build/excellence-grid-promotion-tests.log` y `build/excellence-grid-promotion-packages.log`. [Matriz de pruebas](docs/TEST_MATRIX.md)
- **Compilación BETA local 0.19.133.** Los cinco paquetes con nombres fijos están en `build/excellence-0133-grid-promotion/packages`. Se comprobaron el JAR común, la arquitectura, los tamaños y el SHA-256 de los paquetes. Windows arrancó desde el ZIP con el runtime incluido. Linux y macOS pasaron la inspección de artefactos. El manifiesto usa un dominio reservado de pruebas.
- **Alcance pendiente.** Ampliar la política a escrituras individuales del Explorador y a otros servicios de administración y automatización. Oracle Free sigue pendiente de ensayo en Docker. La autenticidad del manifiesto requiere una autoridad de publicación y un ensayo con la cadena de confianza.

## Project Excellence · aprobación SQL y restauración verificable

- **Editor SQL.** El servicio liga la aprobación al lote revisado, sesión JDBC física, catálogo, esquema y versión de la transacción. La confirmación muestra el lote completo y consume la aprobación una sola vez. La reconexión, el cambio de esquema o el cierre explícito de la transacción exigen una nueva revisión. Las transiciones `USE` escritas en el lote conservan su flujo. La interfaz puede consultar el estado de la conexión mientras el lote mantiene el acceso exclusivo a la sesión.
- **Secuencias y tareas.** El editor distingue cambios de secuencias en `SELECT` y evita ejecutarlos otra vez al preparar resultados editables. Los reportes programados rechazan estas escrituras. Las tareas SQL registran la aprobación y el resultado junto con una huella del archivo. [Funciones de secuencia de PostgreSQL](https://www.postgresql.org/docs/18/functions-sequence.html)
- **Restauración.** Los metadatos, la vista previa y la huella de revisión se leen juntos. Antes de ejecutar, los restauradores comparten una copia temporal que verifica tamaño y SHA-256. Ejecutan desde esa copia y la liberan al cerrar. Una actualización del original durante la restauración queda fuera del lote ya verificado. Esto cubre la importación directa, el respaldo portátil y las tareas SQL. El espacio temporal requerido puede llegar al tamaño del script.
- **Evidencia dirigida.** H2 rechazó el cambio de esquema durante la confirmación, una transacción reemplazada manteniendo Auto-commit desactivado, el SQL sustituido y el reúso de aprobación. PostgreSQL 16.9 con JDBC 42.7.14 rechazó la aprobación emitida antes de terminar el backend y reconectar. H2 y SQLite pasaron restauración. En H2 y MariaDB 12.3.3 con JDBC 4.0.0 se reemplazaron bytes de igual longitud en el archivo original durante la importación y se restauraron únicamente los valores revisados. El programador registró un script permitido y el bloqueo tras modificar el perfil. La batería completa `test.ps1` y el verificador de escritorio terminaron con código 0. Registro local en `build/excellence-write-guard-tests.log`.
- **Preparación de publicaciones.** El script toma la versión del candidato de `VERSION`. El texto del README puede seguir documentando las versiones publicadas en cada canal. Se validaron la sintaxis y la fase previa al empaquetado usando un directorio temporal con `VERSION` y sin README.
- **Paquetes locales BETA 0.19.133.** `build/excellence-0133-write-guard/packages` contiene cinco paquetes de nombres fijos y el manifiesto de prueba. Se comprobaron SHA-256, arquitectura y coincidencia del JAR. El paquete Windows arrancó con el runtime incluido. Linux y macOS pasaron inspección de artefactos.
- **Continuación.** La entrega posterior amplía la política a la cuadrícula y al bloqueo de promoción CLI. Sigue pendiente extenderla a otras rutas de escritura y tareas, completar Oracle Free y firmar los manifiestos.

## Project Excellence · confiabilidad de Oracle y operaciones masivas

- **Matriz remota de 0.19.133, revisión `6b202d8`.** Arrancaron cinco combinaciones de escritorio y pasaron sus regresiones. MySQL, MariaDB y SQL Server aprobaron el laboratorio. PostgreSQL se detuvo antes de abrir la base por HTTP 429 al descargar JDBC. Oracle abrió el laboratorio y se detuvo al recibir un esquema vacío de JDBC. El trabajo de publicación posterior a la matriz quedó omitido. [Ejecución CI](https://github.com/alexo8ec/IDE_Bases/actions/runs/47457489505) · [Oracle](https://github.com/alexo8ec/IDE_Bases/actions/runs/47457489505/job/145476162272) · [PostgreSQL](https://github.com/alexo8ec/IDE_Bases/actions/runs/47457489505/job/145476162262)
- **Corrección local de Oracle.** El sandbox y el respaldo consultan el esquema activo con `SYS_CONTEXT`. El respaldo fija ese propietario para las lecturas de metadatos, datos y vistas. La base de restauración sigue siendo el destino de las sentencias exportadas. [Referencia de Oracle](https://docs.oracle.com/en/database/oracle/oracle-database/26/sqlrf/SYS_CONTEXT.html)
- **Disponibilidad del controlador.** Ante HTTP 429 o 503, la descarga JDBC puede hacer hasta dos reintentos. Respeta `Retry-After` cuando el transporte entrega esa cabecera y verifica el SHA-256 antes de instalar el archivo.
- **Production Guardian, alcance inicial.** Las dos acciones masivas del Explorador exigen escribir el destino mostrado. El servicio vuelve a comprobar la sesión física, el catálogo, el esquema y la lista de tablas antes de escribir. Cada revisión ejecutada es de un solo uso. La auditoría local registra aprobación y resultado con una huella correlacionable sin guardar SQL, filas ni credenciales. El diálogo de error conserva el conteo de sentencias aplicadas cuando la ejecución queda parcial y distingue la reversión fallida de una operación aplicada que requiere reconectar.
- **Pruebas locales del candidato.** PostgreSQL 16.9 con JDBC 42.7.14 verificado por SHA-256 y TLS restauró datos y restricciones, conservó la otra sesión al reconectar y bloqueó la revisión emitida antes de la reconexión. El ensayo de mantenimiento preservó las vistas y comprobó la compensación al encontrar una dependencia. H2 y SQLite verificaron el mantenimiento y la auditoría se comprobó con un archivo temporal. La prueba Swing en Windows comprobó centrado, Cancelar como opción predeterminada y habilitación solo con el destino exacto. La batería completa `test.ps1` terminó con código 0 sobre el código final. Registro local en `build/excellence-0133-final-tests.log`.
- **Paquetes BETA 0.19.133.** La compilación de prueba está en `build/excellence-0133-final/packages`. El verificador confirmó tamaños, SHA-256, arquitectura, dependencias y el mismo JAR en los cinco paquetes. Arrancó el ejecutable Windows con su Java integrado. Linux y macOS quedan verificados en estructura para este candidato. El manifiesto de prueba usa un dominio reservado y los archivos de publicación quedaron fuera de esta prueba.
- **Aceptación pendiente.** Completar Oracle Free en Docker con dos huellas y restauración de Unicode, RAW, clave primaria y valores predeterminados. Luego extender Guardian al editor, CLI y tareas. La autenticidad del manifiesto, la validación con una cuenta restringida y las mediciones de rendimiento siguen abiertas. [Matriz de pruebas](docs/TEST_MATRIX.md) · [Matriz de paridad](docs/PROFESSIONAL_PARITY_MATRIX.md)

## Editor SQL · siguiente entrega en desarrollo

- **Inspeccionar SQL…** resuelve columnas por bloque, incluidas las referencias correlacionadas. Detecta nombres ambiguos y ausentes en proyecciones conocidas y catálogos disponibles. Respeta el alcance de CTE, subconsultas, `LATERAL`, `APPLY` y alias que ocultan un nombre exterior.
- Las columnas de `USING` y `NATURAL JOIN` se cuentan como una cuando el par es inequívoco. Las ramas de `UNION`, `INTERSECT`, `EXCEPT` y `MINUS` se comparan cuando ambas tienen cantidad conocida de columnas.
- El editor detecta más comparaciones con tipos incompatibles en PostgreSQL y SQL Server. El autocompletado comparte el alcance con la inspección, propone alias de salida en `ORDER BY` y conserva comillas, espacios y puntos dentro de identificadores.
- Se probaron nombres calificados y sin calificar, ámbitos anidados, alias duplicados, parámetros e inserción de sugerencias. PostgreSQL 16.9 verificó la lectura de tipos y columnas desde un catálogo real. MariaDB 12.3.3 confirmó ambigüedad, `USING`, referencias correlacionadas y alias de ordenamiento con JDBC. Los patrones T-SQL se comprobaron con pruebas dirigidas de dialecto. [Ámbitos y joins PostgreSQL](https://www.postgresql.org/docs/16/queries-table-expressions.html) · [ORDER BY en SQL Server](https://learn.microsoft.com/en-us/sql/t-sql/queries/select-order-by-clause-transact-sql?view=sql-server-ver17)
- Pasó la batería general durante el desarrollo. El JAR de la revisión final pasó la compilación limpia, las regresiones portátiles, las pruebas de autocompletado Swing y los laboratorios PostgreSQL y MariaDB. Se incorporaron las regresiones del editor al verificador de escritorio.
- Siguen abiertos el análisis de tipos de expresiones completas, la resolución de sobrecargas y la expansión de proyecciones `*` con dependencias no resueltas.

## 0.19.133 · registro de preparación de escritorio

- Los seis archivos de escritorio se regeneraron para STABLE y quedaron en los nombres fijos rastreados de `dist`. La versión, los enlaces HTTPS, los hashes y la selección de paquete para cinco plataformas coinciden con el manifiesto. Pasaron el arranque del ZIP STABLE de Windows y la transición temporal del paquete publicado 0.19.132 a 0.19.133. Android conserva su entrega independiente en el mismo canal.
- Un cambio de `VERSION` integrado en `main` activa el flujo de entrega. Reutiliza los artefactos de la revisión si coinciden con la nueva versión y pasan el verificador. Si la revisión contiene la entrega anterior, genera los paquetes nuevos. La publicación automatizada y la sincronización del enlace histórico ocurren después de la matriz nativa.
- Los archivos preparados de 0.19.133 quedaron incorporados a `main/dist` en `6b202d8`. El trabajo de sincronización del enlace histórico quedó omitido por la matriz fallida.

### Pruebas previas del candidato BETA

- La huella del sandbox Oracle se limita al esquema en el que inició el laboratorio. Si faltan columnas de un objeto de ese esquema, la verificación de recuperación se detiene.
- El respaldo portátil escapa los nombres de esquema para JDBC y comprueba el propietario de las tablas y columnas que devuelve el controlador. El paquete publicado 0.19.132 reprodujo un listado mezclado de `ADISDB_LAB` y `ADISDBXLAB`. Con el ajuste se respaldó únicamente el esquema seleccionado y se restauraron Unicode, bytes, clave primaria y el valor predeterminado en H2. También pasó la restauración SQLite.
- El ensayo Oracle comprueba ahora la longitud de RAW tras la restauración. La ejecución nativa de esta revisión quedó `BLOCKED` antes de abrir Oracle porque el equipo carece de Docker en modo Linux. Sigue pendiente verificar el respaldo y las dos huellas en Oracle Free 23.5.
- La compilación limpia y la batería completa `test.ps1` terminaron con código 0. Registro local: `build/test-0.19.133.log`.
- Los seis artefactos en `build/release-0.19.133` pasaron SHA-256. El manifiesto BETA identificó los cinco paquetes de actualización y mantuvo los campos de Windows para clientes anteriores. El ZIP Windows arrancó con Java integrado y pasó el reemplazo real de 0.19.132 a 0.19.133 en una instalación temporal. En Linux y macOS se verificaron arquitectura, permisos, runtime y contenido. Ese ensayo local comprobó el contenido de Linux y macOS. Los arranques nativos se verificaron después en la ejecución remota de 0.19.133.

## Etapa 0 de excelencia · 4 de diciembre de 2026

**Inicio y resultado local.** 0.19.132, revisión `f785713` y cambios locales de la etapa 0. Al iniciar la etapa, el canal público y sus paquetes correspondían a 0.19.132. [Rúbrica y cobertura](ADISDB_EXCELLENCE_SCORECARD.md) · [Comparativa de 17 productos](docs/COMPARATIVA_IDES_0.19.132.md)

| Bloque | Resultado | Evidencia y alcance |
|---|---|---|
| Matriz repetida en GitHub | 7 de 8 aprobados | Windows x64, Linux x64 y macOS ARM64 pasaron arranque y regresiones. MySQL 8.4.3, MariaDB 11.4.3, PostgreSQL 16.4 y SQL Server 16.00.4145 pasaron migración y compensación. SQL Server completó el ensayo de respaldo/restauración. [Matriz f785713](https://github.com/alexo8ec/IDE_Bases/actions/runs/47424698752) |
| Oracle 23ai Free 23.5 · JDBC 23.26 | `FAILED` en GitHub · corrección local verificada por contrato | `up.sql`, `verify.sql` y `down.sql` terminaron. La huella intentó leer las columnas de `SCHEDULER$_FWQ_ANT`, objeto visible de otro propietario. Se fijó el esquema inicial para las dos huellas. La prueba dirigida comprueba que un objeto externo se excluye, un valor predeterminado cambiado altera la huella y una tabla propia con columnas ilegibles sigue bloqueando la recuperación. [Registro de Oracle](https://github.com/alexo8ec/IDE_Bases/actions/runs/47424698752/job/145362039276) |
| Actualizador Windows | `PASSED` | El caso de ruta corta/larga pasó en GitHub. En Windows local se reemplazó una instalación temporal con el ZIP real de 0.19.130 y el nuevo candidato 0.19.132. Una prueba separada provocó el cierre del lanzador actualizado y comprobó restauración, relanzamiento de la versión anterior y limpieza en una ruta Unicode. El caso de elevación UAC con una cuenta restringida queda `NOT_RUN`. |
| Publicación | Validación local del flujo | Se separaron preparación, pruebas y publicación. Cualquier falla en la matriz impide llegar al trabajo que escribe en GitHub. El candidato se verifica al preparar y al recuperar los archivos. Se validaron el YAML, el orden de trabajos, los permisos y el rechazo de un manifiesto de otra versión y archivos faltantes. Linux ARM64 y macOS Intel se añadieron al flujo local, pendientes de la primera ejecución. |
| Compilación y regresiones locales | `PASSED` | `test.ps1` terminó con código 0. Se repitieron las pruebas dirigidas del actualizador y del laboratorio sobre el JAR limpio del candidato. Pasaron H2 y SQLite, la protección de escritura y la cancelación en los casos de la suite. |
| Paquete de prueba | `PASSED` | ZIP portable Windows x64 y manifiesto BETA en `build/excellence-0132/packages`. 40 078 333 bytes y SHA-256 `2d2496c11cedb7e78a3a4056073e3f09cf43901b6c36eec7cb94c0aac359ca19`. Arrancaron el candidato y el ZIP publicado desde copias temporales. Se confirmó que el ejecutable inicia la CLI con el Java incluido y que un hash adulterado se rechaza. |

**Próximo objetivo de aceptación.** Ejecutar la matriz sobre la revisión que incluya el ajuste de Oracle. El caso Oracle debe capturar las dos huellas, comprobar el retorno al estado inicial y restaurar Unicode, RAW, clave primaria y valor predeterminado en un laboratorio nuevo. Después corresponde Production Guardian para escritura y operaciones masivas, seguido por autenticidad firmada de la distribución. El equipo local carece de un runtime Docker. El rendimiento antes/después quedó `NOT_RUN`. El flujo de publicación modificado permanece local.

## Verificación histórica de la primera publicación 0.19.132

| Comprobación | Resultado de GitHub Actions |
|---|---|
| Publicación | Completada. El canal de Git y el enlace histórico de GitHub Releases sirven el mismo manifiesto. |
| Linux y macOS | Pasaron el arranque del paquete de cada sistema, las pruebas de actualización y las regresiones JDBC. |
| MySQL, MariaDB, PostgreSQL y SQL Server | Pasaron la migración y compensación en Docker. SQL Server también pasó el respaldo y la restauración por JDBC. |
| Windows | El paquete inició. La prueba de relanzamiento falló al comparar el alias corto de TEMP con la ruta larga del mismo ejecutable. |
| Oracle | Oracle 23ai Free aplicó, verificó y ejecutó la compensación. El controlador cerró la lectura del valor predeterminado antes de calcular las huellas. El respaldo y la restauración quedaban después de ese paso. |

[Resultados de la matriz publicada](https://github.com/alexo8ec/IDE_Bases/actions/runs/47343232509)

## Correcciones en desarrollo

- **Editor SQL.** La inspección comprueba referencias con alias o nombre de tabla y las columnas que exponen las CTE y subconsultas con proyección conocida. Respeta nombres entre comillas, renombres de columnas y el alcance del bloque. Deja sin advertencia las proyecciones incompletas, como `SELECT *`.
- **Navegación.** El resultado muestra línea, columna, incidencia e identificador. **Ir a la incidencia** selecciona el token exacto en la consulta, también en selecciones parciales y lotes de varias sentencias. Si cambia el texto o la conexión, se descarta el resultado anterior.
- **Pruebas del editor.** Pasaron siete suites de autocompletado, lectura de scripts, edición, pestañas y lotes. PostgreSQL 16.9 en una instancia desechable comprobó avisos de catálogo y de proyección, rangos exactos, respaldo, restauración y reconexión.
- El catálogo y la verificación de migraciones leen los valores predeterminados de Oracle antes de consultar la posición y otros campos posteriores. La huella conserva esos valores y sigue comprobando la recuperación tras la compensación. La prueba nativa de Oracle comprueba también el valor predeterminado al restaurar.
- La prueba de actualización de Windows compara las rutas reales de los ejecutables. El empaquetado, el instalador y la verificación de Windows usan carpetas temporales independientes que se limpian al terminar. La repetición con estos cambios queda registrada en la etapa 0.
- La compilación aislada de Windows verificó el instalador y el módulo criptográfico del Java incluido. Pasaron las regresiones de migración en H2 y de lectura de metadatos que reproducen el orden de lectura de los valores predeterminados de Oracle.

## Avance de 0.19.132

- El menú **Operaciones de base de datos** ofrece vaciar filas conservando la estructura o eliminar tablas. AdisDB revisa el alcance y las claves foráneas antes de confirmar. En PostgreSQL 16.9 se comprobó el orden de eliminación de filas entre esquemas, el bloqueo por una vista dependiente, la reversión y la conservación de una vista independiente. También pasaron las pruebas en H2 y SQLite.
- **Tareas programadas → Programar migración…** usa recetas con conexiones y mapeos guardados. La creación de tablas se agenda una vez. La comparación por clave y la copia incremental admiten recurrencia. El ensayo H2 comprobó almacenamiento, credenciales independientes, reanudación sin duplicados, rechazo de cambios en la receta o estructura y exclusión entre ejecutores.
- Los paquetes de Windows, Linux x64/ARM64 y macOS Intel/Apple Silicon reemplazan los archivos de nombre fijo. El canal estable conserva el APK de Android. Las comprobaciones locales verificaron SHA-256, arquitectura, permisos y contenido. El paquete de Windows arrancó con su Java incluido.
- El flujo usado en la primera publicación sincronizó el enlace histórico y ejecutó la verificación nativa a continuación. La etapa 0 cambia el orden y deja el disparo de una publicación a cargo del responsable del repositorio.

## Avance de 0.19.131

- **Migrar tablas relacionadas…** tiene tres operaciones. **Crear tablas y copiar** prepara una base o esquema nuevo. **Comparar filas** y **Copiar filas faltantes** usan tablas existentes y requieren claves primarias compatibles. La revisión permite editar el nombre de destino de cada columna.
- **Guardar tarea** conserva las referencias a los perfiles, el alcance y el mapeo en un archivo JSON. **Abrir tarea** restaura esas opciones desde el asistente de la tabla de origen. El archivo contiene identificadores de perfiles, nombres de objetos y opciones de copia.
- La comparación distingue filas iguales, faltantes, distintas y presentes solo en destino. La copia agrega únicamente claves faltantes y conserva las demás filas. Una cancelación o un error revierte la transacción completa. Las pruebas reprodujeron una cancelación entre tablas, una segunda ejecución sin duplicados y la carga incremental de H2 a PostgreSQL 16.9.

| Comprobación | Resultado del corte |
|---|---|
| Windows x64 | Arrancaron los lanzadores de 0.19.130 y 0.19.131. La prueba de reemplazo con los ZIP reales pasó en una instalación temporal de 0.19.130, incluidas las rutas largas del directorio de pruebas. Pasaron la lectura de manifiestos, la reconexión JDBC y la configuración de túneles SSH. |
| PostgreSQL 16.9 | Pasaron respaldo y restauración en bases desechables. Al cerrar la sesión de prueba desde el servidor, el cliente abrió otra y recuperó la base y el esquema. La segunda sesión conservó su conexión. También pasó la promoción en un laboratorio TLS. |
| MariaDB 12.3.3, SQLite y H2 | Pasaron los circuitos de respaldo y restauración. MariaDB se probó con 1 205 filas y con un volcado de su herramienta nativa. |
| SQL Server 17.00.1000 | Pasó la transferencia de índices y el respaldo y restauración por JDBC en dos bases temporales. Se verificaron Unicode, datos binarios, identidad, CHECK e índice filtrado. |
| Oracle | Se conservó la longitud de las columnas RAW en la generación de SQL y se añadió un ensayo de restauración entre instancias aisladas. La ejecución se detuvo antes de abrir Oracle, porque el equipo carece de Docker en modo Linux. |
| Linux y macOS | El flujo **Verificar laboratorios SQL** prepara pruebas en los tres sistemas, incluido el arranque del paquete, la regresión de reconexión y respaldo, y el reemplazo de una aplicación temporal en macOS. Falta la ejecución en los sistemas destino. |

En ese corte seguían pendientes la ejecución programada de migraciones, las pruebas nativas de Oracle y la cobertura de versiones y permisos por motor.

La beta 0.19.131 se verificó localmente. Sus copias locales se retiraron al preparar la 0.19.132.

## Avance de 0.19.130

- En el Explorador de objetos, abre el menú de una tabla y elige **Migrar tablas relacionadas…**. Selecciona una conexión y una base o esquema de destino. El plan incluye las tablas padre transitivas de la tabla elegida. Activa la opción de dependientes para incluir también las hijas y las tablas que estas referencian.
- La revisión muestra todas las tablas y sus claves foráneas antes de escribir en el destino. El asistente copia la estructura y las filas completas, aplica las relaciones y muestra los totales. El destino debe estar libre de tablas con los nombres seleccionados. Cuando dos esquemas contienen el mismo nombre, el plan requiere resolver esa colisión.
- Se reutiliza la conversión de estructura y datos JDBC. La comprobación de claves comprende relaciones compuestas y ciclos. SQLite admite la base principal. Las reglas sin traducción segura se indican antes de escribir cuando el catálogo permite detectarlas.
- Las pruebas H2 y SQLite cubren el orden de carga, tablas no relacionadas, ciclos, relaciones compuestas, cancelación, verificación de claves y el rechazo de destinos con tablas existentes. H2 → PostgreSQL 16.9 → H2 pasó la comprobación de filas, fecha, Unicode, clave foránea e identidad posterior a la carga. MariaDB 12.3.3 migró dos tablas relacionadas entre bases y rechazó una fila huérfana de clave compuesta. La cobertura por combinación de motores y tipos propietarios continúa en la matriz nativa.
- Se verificaron el instalador y el ZIP de Windows x64, los DEB de Linux x64 y ARM64 y los ZIP de macOS Intel y Apple Silicon. Pasaron las comprobaciones de versión, SHA-256 y contenido de la aplicación. El manifiesto estable incluye los cinco paquetes de actualización y conserva los campos de compatibilidad para el ZIP Windows. La instalación y la actualización en Linux y macOS requieren pruebas en esos sistemas.

## Avance de 0.19.129

- El explorador separa la pérdida de la sesión de un fallo transitorio al usar una conexión auxiliar. El mensaje identifica el perfil y mantiene el nodo con la opción **Reconectar**. **Actualizar** recupera el perfil interrumpido que se seleccionó.
- La recuperación usa el perfil original y las credenciales guardadas. Para PostgreSQL conserva la base seleccionada y vuelve a abrir el túnel SSH cuando corresponde. El resto de las sesiones permanece conectado y la recuperación no repite sentencias SQL.
- Pasaron las pruebas de diagnóstico para una conexión perdida y una conexión auxiliar fallida, recuperación y aislamiento de sesiones administradas, y configuración de túneles SSH.

**Paquetes de prueba.** `dist/0.19.129` contiene el instalador EXE y el ZIP portátil para Windows x64, los DEB para Linux x64 y ARM64 y los ZIP para macOS Intel y Apple Silicon. Se comprobaron los SHA-256 de los seis archivos, la versión del instalador, la arquitectura de los runtimes, la coincidencia del JAR y la salida de versión de la CLI. El manifiesto BETA acompaña la entrega local. La ejecución nativa en Linux y macOS queda pendiente.

## Avance de 0.19.128

- Respaldo e importación SQL. El diálogo PostgreSQL abre una conexión independiente a la base seleccionada. SQL Server cambia al catálogo seleccionado y escribe las tablas y vistas con nombres relativos a su esquema. La importación verifica el SHA-256 del archivo revisado y detiene los respaldos SQL Server antiguos que escribían nombres con el catálogo de origen.
- PostgreSQL conserva los datos, identidades, columnas generadas, índices, claves foráneas y restricciones CHECK del alcance ensayado. La restauración crea el esquema y ordena las vistas dependientes después de las tablas. Las extensiones, permisos, rutinas y herramientas nativas conservan sus propios requisitos.
- SQL Server incluye valores Unicode, inserción de identidades explícitas, índices de filas, CHECK compatibles y claves foráneas en el respaldo lógico. LocalDB 17.0.4025.3 confirmó la ejecución de los casos T-SQL de identidad, Unicode, binario, CHECK e índice filtrado. La prueba completa de respaldo e importación por JDBC está preparada en la matriz Docker.
- Inspección SQL. El editor usa una conexión auxiliar de lectura para avisar sobre columnas calificadas ausentes e incompatibilidades evidentes de texto con columnas numéricas en PostgreSQL y SQL Server. El análisis de expresiones, tipos complejos y firmas sobrecargadas sigue pendiente.
- Promoción. La CLI ejecuta verify.sql en el destino antes de registrar la versión y admite una CA explícita para PostgreSQL. La compensación depende del soporte transaccional del motor.

### Evidencia de la compilación de prueba

| Motor o flujo | Resultado |
|---|---|
| PostgreSQL 16.9 | Respaldo SQL generado por AdisDB e importado en otra base. La prueba comparó Unicode, binarios, una columna generada y dos vistas dependientes. El destino rechazó valores fuera del CHECK, claves foráneas huérfanas y duplicados del índice funcional filtrado. Una inserción posterior usó la identidad siguiente. Se rechazó un archivo modificado y se revirtió un INSERT seguido de SQL inválido. |
| MariaDB 12.3.3 | Se restauraron respaldos de AdisDB y de mariadb-dump con 1 205 filas en la tabla principal. Pasaron las comprobaciones de estructura, datos, rutinas, triggers, vistas, eventos, binarios y decimales. |
| H2 y SQLite | Pasó el respaldo y la importación de estructura y datos. SQLite conservó además la columna generada, el CHECK y el índice funcional filtrado de la prueba. |
| SQL Server LocalDB 17.0.4025.3 | Se comprobó el SQL de identidad, Unicode, binarios, CHECK e índice filtrado en dos bases desechables. La prueba completa de los servicios por JDBC permanece pendiente, al igual que la matriz Docker cuando el equipo carece del runtime. |
| Staging PostgreSQL con TLS | La CLI aplicó un artefacto aprobado una vez y omitió su repetición. Una promoción hacia un segundo destino se revirtió cuando verify.sql no encontró evidencia. El laboratorio usó una CA temporal y TLS con verificación de nombre. El staging externo requiere la infraestructura de ese ambiente. |

El ZIP portátil de Windows x64 y su manifiesto BETA se generaron en `build/qa-restore-release-128`. Se verificaron la versión 0.19.128 del JAR y de la CLI, los 39 973 327 bytes del ZIP y su SHA-256 `aad04f037d64117914c5dfd40ba554f0d2c06a05ddeb49c4e21acbfad255346d`. Es una compilación local de prueba.

## Avance de 0.19.127

| Área | Estado | Alcance |
|---|---|---|
| Matriz nativa Docker | Bloqueada en el equipo local | Compose incluye PostgreSQL y SQL Server con casos que prueban la aplicación y compensación de la migración, índices con filtros y columnas incluidas y rechazo de datos por CHECK. Este equipo carece de Docker y WSL. |
| Transferencia de índices | Implementada, verificación nativa por motor pendiente | PostgreSQL a PostgreSQL usa la definición nativa de índices válidos, incluidas expresiones, filtros y columnas incluidas. SQL Server a SQL Server reconstruye índices de filas compatibles. Quedan pendientes las variantes físicas, particiones, XML, columnstore y restricciones de exclusión. |
| Restricciones CHECK | Implementadas | Se copian expresiones nativas en rutas admitidas y comparaciones numéricas sencillas entre dialectos. Los modos estricto y compatible bloquean una pérdida de validación. El modo de mejor esfuerzo identifica las restricciones omitidas. |
| Dependencias SQL dinámicas | Parcial | Se remapean referencias explícitas en literales directos de PREPARE y EXECUTE IMMEDIATE en la familia MySQL/MariaDB. Los scripts que construyen su SQL con variables o expresiones conservan una indicación de revisión manual. |
| Inspección del editor | Parcial | **Inspeccionar SQL** revisa la selección o el documento y muestra alias y CTE duplicados por bloque. El alcance de catálogo, tipos, funciones sobrecargadas y validaciones específicas de cada motor sigue abierto. |
| Promoción por ambiente | Implementada en CLI y flujo manual | Exige artefactos versionados aprobados, confirmación de ambiente y destino y credenciales externas. Usa una copia temporal verificada y registra huellas y versiones. El despliegue en staging o producción requiere validar el flujo con infraestructura y credenciales de cada ambiente. |

**Verificación local.** Pasaron siete clases de prueba sobre el JAR incluido en el ZIP. H2 y SQLite rechazaron valores que violaban CHECK después de una copia. SQLite aplicó una promoción aprobada, omitió su repetición y rechazó el ambiente incorrecto y el archivo verify.sql alterado. MariaDB 12.3.3 verificó CHECK, una clave foránea, un índice único por prefijo y rutinas con referencias estáticas, PREPARE y EXECUTE IMMEDIATE. La matriz Docker se intentó para MySQL, MariaDB, PostgreSQL, SQL Server y Oracle. Los cinco motores se detuvieron antes de iniciar por falta del runtime. Se validó la sintaxis de los bloques Bash de los tres flujos.

**Paquete local.** El ZIP portátil Windows x64 y su manifiesto BETA están en `build/qa-promotion-release-127`. El ZIP pesa 39 956 466 bytes. Su SHA-256 es `66052605d02b46dfde0ad65a40802bf92b6bd11664deb4697f32dc39a76b501b`. Se verificaron el contenido del ZIP, la versión interna y la salida de la CLI. El ensayo de promoción en un servidor de staging o producción sigue pendiente.

## Avance de 0.19.126

- La copia SQLite → SQLite conserva la expresión, el filtro y la unicidad de los índices. El modo estricto rechaza una definición que el destino no puede representar. MySQL/MariaDB conserva la longitud de los prefijos de índices BTREE dentro de la misma familia.
- La copia de estructura conserva referencias inmediatas con columnas ordenadas a padres del mismo catálogo o esquema cuando el destino es H2, MySQL, MariaDB o PostgreSQL. Los padres y las filas referenciadas deben existir en el destino. Las autorreferencias apuntan a la tabla copiada. Un padre de otro esquema, una clave diferida o una acción incompatible requiere revisión.
- Antes del reemplazo, AdisDB comprueba que las tablas vecinas no dependan del nombre original por una clave foránea. La copia de estructura exige terminar la transacción activa del destino antes de emitir DDL.
- Los borradores de rutinas MySQL/MariaDB remapean referencias estáticas en `FROM`, `JOIN`, `INTO`, `UPDATE` y `CALL`. Las referencias cualificadas a otras bases aparecen en las notas del borrador. SQL dinámico y referencias fuera de esos contextos requieren revisión manual.
- Pasaron ocho comprobaciones con el JAR final. H2 conservó una relación compuesta con cascada, SQLite aplicó un índice parcial y funcional y MariaDB 12.3.3 verificó el prefijo único, la clave foránea y la ejecución de la rutina contra la base destino. El laboratorio MariaDB también pasó compensación de DDL, cancelación y pruebas con privilegios restringidos.
- El ZIP portátil de Windows x64 está en `build/qa-transfer-release-final/AdisDB-0.19.126-win64.zip`. La versión interna, el JAR, el tamaño y el SHA-256 `752979ea4d62e0c2fdf7a8f095a6ca4ac71e713e630e827866ce708a68cbbeb4` se verificaron localmente.
- Siguen abiertas la matriz de Docker, los índices con opciones propietarias de PostgreSQL y SQL Server, las restricciones `CHECK` y el despliegue automatizado por ambiente.

## Avance de 0.19.125

- Editor SQL con alcance de CTE y subconsultas, transferencia de índices ordinarios, borradores de rutinas compatibles y validación de migraciones mediante CLI y GitHub Actions.
- Pasaron 13 pruebas dirigidas contra el JAR del paquete. H2 conservó índices únicos y compuestos y SQLite rechazó un duplicado después de copiar desde H2. La lectura del borrador T-SQL conservó el cuerpo de la función hasta `GO`.
- La CLI pasó prevalidación, plan y ejecución H2. Rechazó el motor incorrecto, la aprobación ausente, la dependencia inexistente y una verificación sin filas. Se comprobó la sintaxis Bash del flujo de CI.
- ZIP portátil Windows x64 en `build/qa-workflows-release-final/AdisDB-0.19.125-win64.zip`. Se verificaron la versión interna y el SHA-256 `46690eaca2bb28a671473d758e313029f41dd0776e871861f20e062ba0b73466`. El paquete de prueba no se publicó.
- La prueba Docker opcional incluye crear, llamar y eliminar la función traducida en PostgreSQL y SQL Server. Queda pendiente ejecutarla con esos motores y revisar equivalencia y permisos en la matriz nativa.
- La [comparativa actualizada](docs/COMPARATIVA_IDES_0.19.125.md) documenta las pruebas, las limitaciones por motor y la puntuación comparativa.

## Avance de 0.19.124

- El JAR incluye la plantilla Compose que usa Database DevOps, también al ejecutar fuera del repositorio. Docker asigna cada puerto en `127.0.0.1`. El IDE consulta ese puerto y comprueba el Docker local antes de abrir JDBC. PostgreSQL, SQL Server y Oracle preparan el controlador verificado antes de crear el contenedor.
- El diálogo muestra la preparación mediante una barra de progreso. La cancelación detiene la preparación, o espera a que el servicio termine su operación SQL y ejecute la limpieza, antes de habilitar otra prueba. Cambiar de carpeta invalida la selección del resultado en la pantalla.
- El actualizador rechaza versiones anteriores, contrasta el tamaño declarado además del SHA-256 y limita las descargas. Los manifiestos antiguos sin tamaño siguen funcionando. El instalador integrado de macOS comprueba el número de versión del paquete antes de sustituir la aplicación.
- La compilación Unix agrega el marcador de versión, historial y biblioteca SSH. El flujo manual **Verificar laboratorios SQL** prueba los proveedores con artefactos que pasan y fallan `verify.sql`.
- Pendientes de validación externa. MySQL, MariaDB, PostgreSQL, SQL Server y Oracle en Docker, matriz de privilegios por versión y ejecución de actualizaciones en macOS. La firma del manifiesto, la protección contra replay y el almacenamiento de metadatos de confianza siguen abiertos.

### Evidencia de 0.19.124

- Compilaron todas las pruebas Java. Pasaron 10 pruebas dirigidas de Explorador, H2, SQLite, aprobación y política de migraciones, Database DevOps, tres vías, historial y actualizador.
- `SandboxProvidersTest` pasó también desde el JAR instalado en la imagen de prueba, fuera de la raíz de fuentes. El JAR contiene la plantilla y la versión 0.19.124.
- El script Unix compiló desde una copia limpia bajo Git Bash en Windows. Se verificaron el marcador de versión, el manifiesto del JAR y la biblioteca SSH.
- `build/qa-professional-release` contiene el ZIP portable de Windows x64, dos DEB Linux y dos ZIP macOS. Pasaron la validación estructural y la selección por plataforma, longitud y SHA-256 del manifiesto de prueba. Queda pendiente la instalación nativa en Linux y macOS. Estos archivos de prueba están fuera del canal público.

## Entregado y verificable en código

- Catálogo JDBC normalizado con identidad, capacidades, cobertura, dependencias y huella estructural.
- Lecturas de Database DevOps en segundo plano con conexión auxiliar, progreso por fases, cancelación, timeout y preservación de resultados anteriores.
- Comparación base/repositorio/tres vías con resoluciones explícitas y artefactos revisables.
- Copia multimotor de tablas con traducción de tipos/defaults, políticas de compatibilidad y staging seguro.
- Sandbox aislado con evidencia, verificación, limpieza compensatoria y proveedor H2 en memoria.
- Prevalidación del artefacto: `up.sql` y `verify.sql` obligatorios; `down.sql` opcional.
- Aprobación de migración mediante `approval.json`, ligada a los hashes de los archivos, motor, destino aislado, ejecución del proveedor y huellas estructurales.
- Validación en el flujo de migraciones: los artefactos marcados por Database DevOps se rechazan si falta la aprobación, cambia el hash o no coincide el motor de destino; las migraciones antiguas mantienen compatibilidad.
- Revisión final de despliegue: antes de ejecutar se muestra destino, motor, migraciones y controles de aprobación; la ejecución solo comienza con el botón explícito de aplicar.
- Auditoría local del despliegue: registra `MIGRATION_APPLY` con resultado y huella de versiones, sin persistir SQL, datos ni credenciales.
- Promoción controlada: la revisión final exige seleccionar `laboratorio`, `staging` o `produccion`, confirmar el ambiente y registra esa decisión.
- Destino independiente durante la promoción: la revisión final enumera las sesiones JDBC abiertas, permite elegir una conexión distinta de la fuente y vuelve a validar el plan contra ese destino antes de ejecutar.
- Perfiles por ambiente: `MigrationEnvironmentStore` guarda solo el identificador del perfil elegido; la revisión final verifica el vínculo y bloquea el despliegue si el perfil requerido no está abierto.
- Políticas por ambiente: `MigrationEnvironmentPolicy` bloquea perfiles o sesiones en solo lectura; producción exige aprobación de sandbox para cada pendiente y la frase `PRODUCCION`, y un vínculo existente no se puede sustituir sin desvincularlo.
- Sandbox real por motor: `SandboxProviders` crea proyectos Docker Compose aislados para MySQL, MariaDB, PostgreSQL, SQL Server y Oracle, usa credenciales exclusivas de `labs/.env`, espera disponibilidad JDBC y elimina recursos al finalizar; MongoDB no acepta migraciones SQL.
- SQLite/H2: proveedores temporales locales; SQLite usa un archivo de prueba que se elimina al finalizar.
- Limpieza de fallos Docker: los recursos parciales se eliminan también si `compose up --wait` falla antes de abrir JDBC.
- Aprovisionamiento integrado: el IDE copia el Compose incluido y genera credenciales aleatorias en `%LOCALAPPDATA%\\AdisDB\\labs` (o en `ADISDB_LABS_DIR`) sin exigir editar `.env` a mano.
- Corrección de sandbox SQLite: el proveedor crea el archivo temporal antes de abrir JDBC; evita el error de archivo SQLite inexistente al validar migraciones desde una conexión SQLite.
- Build reproducible: `build.ps1` acepta `-BuildRoot` o `ADISDB_BUILD_DIR` para compilar fuera de carpetas sincronizadas; la ruta `build` se mantiene por defecto y se verificó una salida aislada.
- Revisión de tres vías: la lista de objetos y las tres fuentes usan un divisor vertical arrastrable, alturas mínimas y una ayuda visible; `ThreeWayReviewPanelTest` evita que el contenido se monte o desaparezca.
- Verificación de entrega corregida: `tools/verify-release-artifacts.ps1` comprueba el manifiesto STABLE versionado, el SHA-256 real del ZIP y `app/adisdb-version.txt` cuando no existe un manifiesto multiplataforma.
- Actualización desde manifiesto con hash SHA-256, centro de notificaciones, licencia visible y documentación de release.
- Distribución multiplataforma 0.19.118: DEB Linux x64/arm64 y ZIP macOS x64/arm64 generados offline con runtimes Temurin 17 nativos, hashes `.sha256` y catálogo `dist/platform-packages.json`.

## Parcial

- Database DevOps persiste el perfil por ambiente y aplica confirmaciones diferenciadas. La matriz de privilegios efectivos sigue pendiente.
- Catálogos nativos de varios motores tienen contratos y mocks, pero falta validación por versión, edición y permisos reales.
- MongoDB tiene exploración MQL; escritura controlada, `explain` y comparación documental avanzada siguen pendientes.
- CLI, MCP, CI/CD, Impact Analyzer, Time Machine, Performance Advisor, Health Center y SQL Testing Studio no están completos.

## Bloqueado por entorno externo

- Laboratorios reales MySQL/MariaDB, PostgreSQL, SQL Server y Oracle: requieren Docker/Testcontainers, controladores, versiones y credenciales aisladas.
- Batería integral con IA local, portapapeles y pruebas gráficas: requiere una sesión Windows interactiva.
- Firma pública del manifiesto: requiere certificado/autoridad de firma legítimos.

## Verificación de 0.19.118

- Compilación dirigida de todas las fuentes con JDK 17: OK. `build.ps1` no devolvió control en esta sesión por el bloqueo de archivos de OneDrive durante la limpieza de `build/classes`; el JAR y el paquete se regeneraron con las clases verificadas.
- `MigrationApprovalServiceTest`: OK contra H2 real en memoria; creación, lectura, validación y rechazo tras modificar el artefacto verificados.
- Paquete anterior comprobado antes de regenerar: `dist/AdisDB-0.19.113-win64.zip`.
- El código de perfiles persistentes y la revisión final compilaron con JDK 17.
- Paquete anterior: `dist/AdisDB-0.19.115-win64.zip`, 39.813.581 bytes, SHA-256 `8dc5741d02297d758a7021ecbaef205d55f42fad34c48f1b10b105fa6167505e`.
- El contrato `MigrationEnvironmentPolicyTest` se compiló y verificó con reglas de ambiente, destino cerrado y aprobaciones de producción.
- Paquete actual: `dist/AdisDB-0.19.116-win64.zip`, 39.512.339 bytes, SHA-256 `ec4a25786c63a1edc905c5dfc4b65f2b5f97d4749f48c6542b4b105112a66732`.
- `tools/verify-release-artifacts.ps1`: OK; el manifiesto, el hash, el marcador interno y la configuración del lanzador coinciden con 0.19.116.
- La comprobación de laboratorios 0.19.117 no encontró Docker en el entorno; MySQL/MariaDB, PostgreSQL, SQL Server y Oracle siguen `BLOCKED` sin evidencia inventada.
- `tools/verify-platforms.py`: validación estructural OK para los cuatro paquetes Linux/macOS (SHA-256, arquitectura, permisos, lanzadores, JAR, metadatos y licencias). El chequeo automático de `bash -n` no puede ejecutarse en este runner Windows por una restricción de Git Bash y queda como comprobación pendiente en Linux/macOS.
- `SandboxProvidersTest`: OK; selecciona los cinco proveedores Docker y el proveedor SQLite sin arrancar contenedores. La disponibilidad host sigue `BLOCKED` para Docker porque `docker` no está instalado.
- Paquete anterior: `dist/AdisDB-0.19.117-win64.zip`, 39.521.109 bytes, SHA-256 `24c71f74753522b8166a92143ef09aedb612d45c9f1742b08c178b051f6285e`.
- `tools/verify-release-artifacts.ps1`: OK; verificó manifiesto, SHA-256 y marcador interno de la entrega anterior antes de regenerar la nueva.
- `SandboxProvidersTest`: OK para MySQL, MariaDB, PostgreSQL, SQL Server, Oracle, SQLite y rechazo correcto de MongoDB; `MigrationEnvironmentPolicyTest`: OK.
- `MigrationSandboxServiceTest`: OK contra H2 real en memoria; aislamiento, `verify.sql`, limpieza compensatoria y cancelación verificados.
- Paquete de prueba regenerado: `dist/AdisDB-0.19.118-win64.zip`, 39.356.028 bytes, SHA-256 `221faa80e08b78d8575c9da593153d59b0ed580d056cd37dc6570be6f827ed00`.
- `tools/verify-release-artifacts.ps1`: OK; el manifiesto, el hash, el marcador interno y la configuración del lanzador coinciden con 0.19.118.
- Auditoría local del 3 de diciembre de 2026: `build.ps1`, `SandboxProvidersTest`, `MigrationSandboxServiceTest`, `MigrationApprovalServiceTest`, `MigrationEnvironmentPolicyTest`, `TableCopyStagingTest`, `DatabaseDevOpsPanelTest`, `ThreeWayReviewPanelTest` y las pruebas SQLite: OK. El runner integral se detuvo en `AiClientTest` por la restricción de loopback del entorno; la prueba pasó al repetirla con permiso local. Ver `docs/AUDIT-0.19.118-2026-12-03.md`.
- Paquetes multiplataforma generados: `dist/AdisDB-0.19.118-linux-x64.deb`, `dist/AdisDB-0.19.118-linux-arm64.deb`, `dist/AdisDB-0.19.118-macos-x64.zip` y `dist/AdisDB-0.19.118-macos-arm64.zip`; sus hashes y runtimes quedan registrados en `dist/platform-packages.json`.

## Entrega de escritorio 0.19.119

- Compilados el instalador y el ZIP de actualización para Windows x64, los DEB de Linux x64 y ARM64 y los ZIP de macOS Intel y Apple Silicon.
- `dist/update-manifest.json` ofrece un paquete por plataforma y conserva los campos de compatibilidad para Windows. `dist/release-manifest.json` y `dist/SHA256SUMS.txt` inventarían y verifican los archivos de entrega.
- El actualizador seleccionó y verificó localmente los cinco paquetes. Las pruebas de consulta entre bases, paginación, seguridad de consultas, historial y actualización pasaron. La verificación cruzada comprobó los archivos y lanzadores desde Windows. Falta probar instalación y arranque en Linux y macOS.
- Entrega generada localmente. El canal HTTPS requiere publicar el manifiesto y los paquetes en las rutas indicadas para que AdisDB los ofrezca.

## Entrega de escritorio 0.19.120

- Los clientes nuevos reconocen el enlace oficial histórico de GitHub Releases y el enlace actual de `main`. El flujo de publicación estable ofrece el mismo manifiesto en ambos enlaces y conserva la entrada de Windows que leen los clientes antiguos.
- El mismo SELECT sobre tablas de 58, 57 y 58 columnas pasó con Connector/J y un servidor MariaDB temporal, usando USE entre bases. Las pruebas de diagnóstico también pasaron con finales de línea de Windows.
- Verificación remota del 3 de diciembre: el manifiesto de `main` sirve 0.19.120 para las cinco plataformas. El enlace histórico de GitHub Releases sigue sirviendo 0.10.4. Falta sincronizarlo con **Publicar AdisDB**, `STABLE` y `prebuilt`.

## Mejora local posterior a 0.19.120

- El sandbox compensa una aplicación parcial y bloquea la aprobación si, después de `down.sql`, cambia la estructura de tablas, vistas o columnas según JDBC.
- SQLite consume cada resultado JDBC una vez y completa la verificación de la migración. Si el proveedor falla al cerrar, la ejecución no devuelve una aprobación válida.
- Evidencia nativa en MariaDB 10.4.32 con JDBC 4.0.0. Quedan por probar los proveedores Docker, sus versiones fijadas y los perfiles restringidos en esos contenedores.

### Ampliación de pruebas

- H2 y MariaDB comprobaron cancelación durante `up.sql`, compensación del primer DDL y cierre de conexión y recursos.
- En MariaDB 10.4.32 se verificaron permisos efectivos con cuentas de lectura, datos y estructura. La matriz de Docker para motores y versiones fijados sigue pendiente.
- La prueba del artefacto exige que `verify.sql` compruebe la tabla en el esquema de PostgreSQL. Esta prueba se incorporó a los comandos de pruebas de Windows y Unix.
- La batería dirigida pasó 22 de 22 pruebas de migración, catálogo, consultas y actualización. La integración nativa adicional de MariaDB también pasó. El compilado de prueba y las verificaciones se generaron en `build/qa-migration-permissions`.

## Entrega local de escritorio 0.19.121

- Desde un perfil guardado, AdisDB recupera las credenciales en segundo plano y solicita únicamente la que falta o no pudo abrirse. Conserva la otra credencial y guarda la nueva después de una conexión exitosa.
- La prueba de actualización abrió una instancia temporal de MariaDB con los controladores MySQL y MariaDB. La 0.19.121 reutilizó la credencial de prueba protegida por Windows que guardó la 0.19.120.
- El instalador y el ZIP de Windows, los DEB de Linux y los ZIP de macOS quedaron verificados. Los cinco paquetes de actualización incluyen sus dependencias JDBC y SSH y coinciden con los SHA-256 del manifiesto. La instalación y conexión nativas en Linux y macOS siguen pendientes de prueba.
- Para distribuirla desde la aplicación, publica la entrega y el manifiesto estable juntos.

## Próxima tarea exacta

Ejecutar **Verificar laboratorios SQL** en un equipo con Docker y extender la prueba a cuentas de solo lectura, DML y DDL por motor. En paralelo, verificar instalación y actualización en Linux y macOS y completar la firma de distribución. La hoja maestra conserva las transferencias, el editor, la automatización y la inteligencia como entregas posteriores.
