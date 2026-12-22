# AdisDB

## Consultas entre conexiones y edición múltiple

Abre las conexiones que deseas consultar y ejecuta un único SELECT o UNION ALL desde una pestaña de consulta libre. Por ejemplo, con dos servidores MySQL abiertos:

```sql
SELECT u.id, u.nombre1, NULL AS telefono3, 'Sucursales' AS origen
FROM `Sucursales`.`sis_medico`.`users` u
UNION ALL
SELECT u.id, u.nombre1, u.telefono3, 'Humanlabs' AS origen
FROM `Humanlabs`.`humanlabs`.`users` u;
```

El primer nombre identifica el perfil abierto en el explorador. La sintaxis explícita `FROM @` seguida del nombre de conexión, la base o esquema y la tabla funciona también con otros motores JDBC (por ejemplo, `FROM @Humanlabs.public.users`). SQL Server admite además `@Conexion.base.esquema.tabla`. PostgreSQL usa la base a la que está conectado el perfil y el nombre siguiente identifica el esquema. Las ramas sin prefijo se ejecutan en la conexión activa. Cada SELECT puede usar JOIN dentro de su propio servidor. Las tablas sin prefijo de esa rama se resuelven en la conexión elegida para ella.

El IDE lee las ramas en segundo plano mediante sesiones auxiliares de solo lectura. La cuadrícula combina las columnas por posición y conserva las filas duplicadas; requiere el mismo número de columnas. El límite de la barra de consulta determina el tamaño inicial de página, hasta 10.000 filas. Usa las flechas, el número de página, Contar o Recargar para recorrer todo el resultado. Cuando una tabla tiene una clave primaria identificable, se usa un orden estable por clave en ausencia de ORDER BY. Los filtros y el orden de la cuadrícula trabajan con la página cargada. **Exportar…** vuelve a ejecutar todas las ramas y escribe el resultado completo, en cualquier página que estés. Muestra el avance acumulado y permite cancelar. El archivo existente se conserva si una conexión falla o se cancela la lectura. Excel crea otra hoja cada 1.048.575 filas de datos.

Para modificar un registro, selecciona su fila y pulsa **Editar origen**. El IDE identifica la conexión y tabla reales, presenta los campos de esa fila y solicita confirmar el guardado en su origen. Incluye la clave primaria completa de una tabla en cada SELECT. Las columnas calculadas y las conexiones configuradas en solo lectura mantienen sus restricciones. Los JOIN entre servidores y las cláusulas globales ORDER BY, LIMIT, OFFSET o FETCH de una unión requieren una implementación adicional.

En el editor, coloca el cursor sobre una palabra o selecciona un texto y pulsa **Ctrl+D** (también **Cmd+D** en macOS). Cada pulsación añade una coincidencia exacta. Escribe o pega para modificar todas las coincidencias seleccionadas y sigue escribiendo con los cursores activos. Escape vuelve a un solo cursor. Deshacer revierte una edición simultánea en todas las coincidencias.

## Primeros pasos

- En una instalación nueva sin conexiones guardadas, **Primeros pasos → Probar con una base de ejemplo** compara dos archivos temporales SQLite. También puedes abrirlo desde **Ayuda**. **Ensayar el cambio** ejecuta la migración, verifica la fila de ejemplo y comprueba la limpieza. Si falta el controlador SQLite, AdisDB lo descarga al preparar el ejemplo.
- **Conectar MySQL** y **Conectar PostgreSQL** abren el formulario con el motor elegido. **Usa tu conexión** permite ejecutar `SELECT 1` y abrir **Comparar dos tablas**. **Importar perfiles** acepta conexiones TCP básicas de pgAdmin y DBeaver en JSON. Los perfiles importados se guardan en solo lectura. Revisa el usuario y TLS en **Editar**.
- Tras **Validar sandbox**, **Ver informe** abre el Markdown con el SQL ejecutado, las verificaciones, la compensación, la huella SHA-256 y el comando para repetir el ensayo con Java 17 y el JAR de AdisDB. Usa **Copiar Markdown** para adjuntarlo a un PR o **Guardar Markdown** para revisarlo en equipo.

En el candidato local **0.19.181**, las consultas SQL comparten la fila de pestañas con las demás herramientas. Sus acciones están en la barra superior para dejar más espacio al editor. La barra identifica el motor y muestra la base, el esquema o el archivo activo. Cada pestaña conserva su límite de filas y su modo de solo lectura. En ventanas estrechas, **Más acciones** mantiene disponibles las opciones de edición y ejecución. [Estado de implementación](IMPLEMENTATION_STATUS.md)

Database DevOps muestra la base y el esquema comparados. En PostgreSQL, pulsa **Comparar ahora** después de cambiar el esquema de la sesión. En SQL Server, elige el esquema al abrir DevOps. Puedes abrir pestañas independientes para otros esquemas de la misma base. Si cancelas la lectura, la interfaz queda disponible y se conserva el resultado anterior. Desplaza el área central o arrastra el separador para ver el selector de cambios y la revisión de **Tres vías**. **Diseñar migración** y **Validar sandbox** quedan en el pie.

Abre **Herramientas avanzadas → Operaciones en segundo plano** para seguir consultas, lecturas y exportaciones. **Límites de ejecución** reúne la concurrencia y el tiempo máximo. Al cancelar una consulta, el editor muestra el estado mientras el controlador termina y queda disponible el resto de la interfaz.

En el **Asistente de IA**, **Generar propuesta** muestra el contenido y el destino antes de enviar. **Revisión SQL** analiza el borrador localmente y señala cambios de sesión, operaciones que requieren revisión e incidencias por línea. **Abrir SQL en consulta nueva** abre el borrador asociado a la conexión y base revisadas.

En PostgreSQL, abre **Base de datos → Administración específica del motor → Bloqueos** para ver el PID que espera y cuál lo bloquea. **Actualizar** toma una nueva muestra. Si la sesión está ejecutando SQL, abre el monitor desde otra conexión a la misma base.

En **Herramientas avanzadas → Explorador NoSQL nativo → MongoDB**, configura el servidor y la carpeta del controlador oficial en **Conexión**. En **Consulta**, escribe el filtro y pulsa **Ver plan de consulta**. Activa **Medir ejecución** para ejecutar la lectura y observar los documentos y claves examinados.

- En MongoDB, **Editar documento…** carga el valor de `_id` como JSON extendido. El cuadro muestra el documento actual y el propuesto. **Aplicar reemplazo** requiere permiso de actualización y comprueba la versión revisada antes de guardar. Para una agregación, abre **Construir agregación…**, agrega y ordena etapas y pulsa **Ejecutar agregación** para ver una muestra limitada.
- En la pestaña **Redis**, indica el servidor, la base lógica y el usuario ACL. **Buscar claves** usa un patrón como `sesiones:*` y permite recorrer el cursor con **Página siguiente**. Selecciona una clave y pulsa **Ver clave** para consultar el tipo, el tiempo de expiración y una muestra. También puedes escribir una clave exacta cuando el rol permite leerla y deniega el recorrido del catálogo.
- En Redis 7 o posterior, **Editar texto…** abre una revisión para la clave exacta. Admite valores UTF-8 de hasta 64 KiB. **Guardar valor** conserva el vencimiento, vuelve a comprobar el destino y solicita que Redis confirme la escritura. El rol necesita permiso sobre la clave y sobre `ACL WHOAMI`, `TYPE`, `PEXPIRETIME`, `GETRANGE`, `WATCH`, `MULTI`, `EXEC` y `SET`.
- Si MongoDB o Redis usan una CA privada, activa **TLS** y pulsa **Elegir CA…** para seleccionar el certificado X.509 de la autoridad. Usa el nombre de servidor incluido en el certificado. La autoridad se aplica a esa pestaña del explorador. **Usar confianza predeterminada** recupera las autoridades del runtime de Java.
- **Cancelar lectura** en MongoDB y **Cancelar** en Redis detienen el trabajo de lectura. Cerrar el explorador también solicita la cancelación. Redis cierra el transporte aunque el servidor siga esperando la autenticación. El monitor del controlador MongoDB puede tardar hasta que venza el plazo del saludo inicial.

En SQL Server, abre **Base de datos → Administración específica del motor → Query Store** para ver el historial disponible de la base activa. Selecciona una consulta para revisar su SQL capturado o el último plan histórico.

En el diseñador ER de MySQL o MariaDB, usa **Base referenciada** para elegir la base del padre. En el visor de planes, las flechas recorren los operadores cuando el diagrama tiene el foco.

Desde **0.19.163**, puedes colocar el cursor en una llamada de PostgreSQL o de SQL Server y elegir **Firma de función…** desde el menú del editor. La ventana muestra el tipo de retorno y distingue una coincidencia exacta de las candidatas. Selecciona una fila para copiar su firma. En SQL Server puedes indicar base y esquema en la llamada, por ejemplo `[Ventas].[dbo].[calcular_total](100)`.

El candidato local **0.19.161** exporta diagramas ER a PNG, JPG y PDF en segundo plano. El menú junto a **Exportar imagen** permite guardar el diagrama completo o un PNG del área visible. **Cancelar exportación** detiene el trabajo antes de que el archivo nuevo reemplace al anterior. Con el foco en las columnas, **Alt + flechas** mueve la tarjeta y **Mayús + F10** abre sus opciones. En **Relaciones de esta tabla**, puedes mostrar la columna referenciada aunque la tabla todavía esté fuera del lienzo. En PostgreSQL, **Modificar relación** permite elegir el esquema de la tabla referenciada desde el diagrama. El selector lee las columnas de la tabla elegida y conserva los nombres entre comillas. El SQL que se abre en una consulta comprueba la base y la definición de la clave antes de modificarla. En SQL Server, el Explorador conserva el esquema del objeto. **Modificar relación** desde el diagrama permite cambiar la tabla referenciada dentro de la misma base, ordenar las parejas de columnas y revisar las acciones referenciales antes de aplicar. Android tiene su propio ciclo de versiones. [Estado de implementación](IMPLEMENTATION_STATUS.md) · [Comparación con otros IDE](docs/PROFESSIONAL_PARITY_MATRIX.md)

En el **Explorador de objetos**, abre el menú de la base o esquema y elige **Operaciones de base de datos**. **Vaciar datos de todas las tablas…** borra las filas y conserva la estructura. **Eliminar todas las tablas…** elimina sus estructuras y filas. En el candidato local, la confirmación muestra las tablas y exige escribir el nombre del destino. Si cambia la sesión o el plan, vuelve a preparar la operación. Para una base PostgreSQL descubierta, abre primero **Usar esta base en una consulta**.

El candidato local también vincula la aprobación del editor al lote y a la sesión. Las restauraciones ejecutan una copia temporal verificada del archivo revisado.

Las descargas de escritorio usan nombres fijos. El repositorio conserva un archivo por formato y arquitectura junto al manifiesto y sus SHA-256. Al integrar un cambio de `VERSION` a `main`, GitHub Actions prepara o reutiliza los paquetes del repositorio y ejecuta la matriz antes de completar la publicación. La descarga de Windows incluye un instalador y el ZIP que usa el actualizador.


En el Explorador de objetos, haz clic derecho sobre la base y elige **Copiar tablas a otra base…**. Marca una o varias tablas, elige el destino y revisa qué tablas padre y claves foráneas se incluirán. Las tablas existentes conservan sus filas y reciben las que faltan por clave primaria. Para copiar desde el menú de una tabla, activa **Incluir tablas padre y conservar las relaciones**.

**Migrar tablas relacionadas…** permite incluir también las tablas dependientes, comparar filas y guardar una tarea reutilizable. El [estado de implementación](IMPLEMENTATION_STATUS.md) detalla los motores y escenarios verificados. La [comparativa comercial](docs/COMPARATIVA_IDES_0.19.132.md) revisa 17 herramientas y la [evaluación de excelencia](ADISDB_EXCELLENCE_SCORECARD.md) registra la evidencia por área.

El estado funcional, la cobertura por motor y la hoja de ruta de paridad con SSMS, DataGrip, DBeaver y herramientas nativas se documentan en [ADISDB_MASTER_ROADMAP.md](ADISDB_MASTER_ROADMAP.md), [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md), el reporte publicado [docs/reporte-estado-0.19.112.md](docs/reporte-estado-0.19.112.md), el reporte anterior [docs/reporte-estado-0.19.118.md](docs/reporte-estado-0.19.118.md), la [auditoría reproducida](docs/AUDIT-0.19.118-2026-12-03.md), la matriz verificable [docs/DATABASE_ENGINE_CAPABILITIES.md](docs/DATABASE_ENGINE_CAPABILITIES.md), la [matriz de pruebas](docs/TEST_MATRIX.md), la matriz de paridad [docs/PROFESSIONAL_PARITY_MATRIX.md](docs/PROFESSIONAL_PARITY_MATRIX.md) y la hoja de ruta por fases [ADISDB_PLATFORM_ROADMAP.md](ADISDB_PLATFORM_ROADMAP.md). Los candidatos de prueba se generan en una carpeta separada de `dist/`.

El laboratorio de motores reales está descrito en [docs/REAL_ENGINE_LABS.md](docs/REAL_ENGINE_LABS.md) y se aprovisiona con el Compose incluido en [labs/docker-compose.yml](labs/docker-compose.yml). Al ejecutar por primera vez, AdisDB copia el Compose a una carpeta privada y genera credenciales aleatorias; no es necesario crear manualmente `labs/.env`. Sus perfiles y credenciales son independientes de las conexiones de usuario; si Docker no está disponible, el estado se conserva como **BLOCKED**.

Esta entrega refuerza la actualización desde la web: el reemplazo espera a que se libere el lanzador de Windows, reintenta operaciones bloqueadas, solicita elevación con argumentos seguros y valida la versión instalada antes de relanzar AdisDB. Los fallos quedan registrados en `%TEMP%\AdisDB-update.log`.

## Respaldos y ensayo de restauración

En **Herramientas avanzadas → Ensayar restauración** selecciona el SQL portátil de estructura y datos y conserva a su lado el archivo `.adisdb.properties`. El diálogo de respaldo portátil genera ambos archivos. En H2 y SQLite puedes ejecutar el ensayo directamente. Para PostgreSQL, elige el directorio `bin` que contiene `initdb`, `postgres` y `pg_ctl`, o deja ese campo vacío para usar Docker local. Cada ensayo restaura en una base temporal y muestra los conteos y el SHA-256.

Desde la versión 0.19.148, usa Java 17 y el JAR de la aplicación para automatizar un respaldo SQL.

```sh
java -jar app/nexodb-studio.jar --cli backup create "Perfil de pruebas" "base_pruebas" "respaldos/2026-12-06"
java -jar app/nexodb-studio.jar --cli backup verify "respaldos/2026-12-06/backup.sql"
java -jar app/nexodb-studio.jar --cli backup rehearse "respaldos/2026-12-06/backup.sql"
java -jar app/nexodb-studio.jar --cli backup rehearse "respaldo-postgres/backup.sql" --pg-bin "C:/Program Files/PostgreSQL/16/bin"
```

El perfil se identifica por su ID o por un nombre único. En SQLite usa `main` y en H2 indica el esquema. En PostgreSQL indica la base del perfil y usa el esquema activo de esa conexión. El catálogo y los permisos del perfil determinan qué objetos puede leer el respaldo. El directorio padre debe existir. El comando entrega `backup.sql` y `backup.sql.adisdb.properties` en una carpeta nueva.

Para crear un respaldo, proporciona la contraseña en `ADISDB_BACKUP_PASSWORD` y, cuando corresponda, el secreto SSH en `ADISDB_BACKUP_SSH_SECRET`. Los comandos devuelven JSON para uso en automatizaciones. El código de salida es `0` al completar, `1` ante un fallo o un respaldo inválido y `2` cuando los argumentos son incorrectos.

Usa `rehearse` con respaldos portátiles de estructura y datos de procedencia conocida. H2 ejecuta el ensayo en memoria, SQLite usa un archivo temporal y PostgreSQL conserva el esquema declarado en el respaldo. SQLite comprueba también si quedaron filas huérfanas. El conteo cubre el total de filas. Para comparar valores o restaurar sobre una base elegida, usa el comparador o el importador de AdisDB.

Para automatizar una restauración, guarda una tarea SQL apuntando al respaldo revisado y a la base de destino. Conserva el archivo `.adisdb.properties` junto al SQL. El programador valida el SHA-256 aprobado y comprueba el manifiesto antes de escribir. Al completar una restauración con manifiesto guarda un informe JSON en la carpeta de salida. `--cli task run <id>` devuelve la ruta del informe en `artifact`.

## Tareas guardadas desde la terminal

Guarda y revisa la tarea desde AdisDB. Desde la misma cuenta del sistema, usa el identificador que devuelve `list`.

```sh
java -jar app/nexodb-studio.jar --cli task list
java -jar app/nexodb-studio.jar --cli task run "<id-de-tarea>"
```

La ejecución usa los perfiles, permisos y credenciales configurados por el programador. Si el archivo revisado cambió o la tarea requiere una nueva aprobación, ábrela en AdisDB para revisar su estado. El resultado `REVIEW_REQUIRED` incluye el motivo en el campo `review`. El informe de transferencia incluye las filas insertadas, faltantes y diferentes. El comando devuelve JSON y un código `0` al completar, `1` si el resultado no fue exitoso, `2` si los argumentos son inválidos, `3` si la licencia no habilita las tareas o `4` si la espera se interrumpió o venció.

## Estado histórico · 0.19.130

La hoja de ruta completa está en [ADISDB_PLATFORM_ROADMAP.md](ADISDB_PLATFORM_ROADMAP.md). Este es el avance real de las fases, no una maqueta:

- **Fase 1 · núcleo y catálogo (iniciada):** `MetadataCatalog` ofrece snapshots inmutables con identidad del motor, usuario, edición detectable, versión de producto/controlador, modo de solo lectura, capacidades, advertencias, dependencias normalizadas y huella SHA-256. SQL Server obtiene la edición mediante `SERVERPROPERTY('Edition')` cuando el permiso está disponible y conserva el valor JDBC como respaldo. Las dependencias de vistas, rutinas y objetos se consultan en bloque cuando el motor las expone; las claves foráneas se conservan como dependencias estructurales. Los adaptadores set-based tienen pruebas de contrato para MySQL/MariaDB, SQL Server, PostgreSQL y Oracle, y SQLite no anuncia dependencias programables. También conserva permisos observados sin ejecutar escrituras: lectura de catálogo/objetos, escritura denegada en sesiones de solo lectura y escritura no comprobada cuando requiere una matriz específica por motor. La lectura adaptativa evita consultas por tabla en catálogos grandes; los snapshots se reutilizan durante 15 segundos por sesión y el botón de comparación puede invalidarlos explícitamente.
- **Fase 2 · base ↔ repositorio (iniciada):** se normalizan tablas, columnas, claves e índices del repositorio y se generan paquetes revisables de migración con `up.sql`, `down.sql`, `verify.sql` y `metadata.json`. Los cambios destructivos no se aplican automáticamente.
- **Fase 3 · tres vías (iniciada):** `ThreeWaySchemaDiff` compara base conectada, `HEAD` y espacio de trabajo local, marca conflictos y evita diseñar migraciones desde conflictos.
- **Fase 3 · revisión visual:** Database DevOps incorpora una pestaña de tres vías con las definiciones de base, repositorio y espacio local; permite registrar una resolución explícita sin ejecutar SQL ni modificar Git.
- **Database DevOps · lectura guiada:** la comparación muestra una barra de progreso mientras lee el catálogo y el repositorio, conserva los resultados anteriores durante una actualización y mantiene visible la tabla de cambios con casillas, selección de fila y acciones de migración en un área dividida.
- **Database DevOps · cancelación segura:** la lectura puede cancelarse desde la misma barra de progreso; se interrumpe el recorrido de metadatos y se conserva la comparación anterior.
- **Database DevOps · lectura aislada:** el catálogo se lee en segundo plano usando una conexión auxiliar de solo lectura; la conexión principal permanece disponible para conectar otra base o ejecutar una consulta.
- **Database DevOps · protección contra bloqueo JDBC:** si no hay una conexión auxiliar disponible, la comparación no reutiliza la conexión principal; informa el motivo y permite reintentar. Al cancelar, la auxiliar se cierra para liberar controladores que dejaron una llamada de metadatos esperando.
- **Database DevOps · tres vías visible:** la tabla de diferencias y las tres fuentes mantienen alturas mínimas legibles; la ventana ya no puede comprimir la revisión hasta mostrar solo una franja indistinguible.
- **PostgreSQL · rutinas nativas:** funciones y procedimientos se enumeran desde `pg_catalog.pg_proc`, incluyendo sus argumentos de identidad para distinguir sobrecargas.
- **PostgreSQL · bases por SSH:** la carpeta **Bases de datos** consulta `pg_catalog.pg_database` sobre la conexión JDBC ya abierta; las bases disponibles también aparecen cuando el servidor se alcanza mediante túnel SSH.
- **PostgreSQL · cambio de base por SSH:** al elegir una base distinta, **Usar esta base** reconstruye la sesión desde el perfil original, conserva las credenciales del túnel SSH y evita consultar objetos de la base anterior.
- **Oracle · rutinas nativas:** funciones y procedimientos se enumeran desde `ALL_PROCEDURES`, conservando propietario, subprograma de paquete y número de sobrecarga.
- **Catálogo nativo por esquema visible:** PostgreSQL y Oracle consultan todos los namespaces accesibles para no ocultar rutinas, secuencias, tipos, extensiones, packages, sinónimos o jobs que no pertenezcan al esquema actual; los permisos del servidor siguen siendo la frontera efectiva.
- **Notificaciones de actualización:** el panel se ancla a la esquina inferior derecha, usa desplazamiento interno para notas largas y conserva accesibles las acciones de detalle e instalación.
- **Campana de notificaciones:** el contador se pinta como insignia circular sobre el icono y se oculta cuando no hay novedades.
- **MongoDB · exploración nativa:** el adaptador centraliza URI, límites de lectura, snapshots acotados de bases/colecciones y cancelación cooperativa sin descargar documentos durante la lectura estructural.
- **MongoDB · integración en conexiones:** el menú contextual de una conexión MongoDB abre el explorador nativo con host, puerto, usuario y base precargados, sin copiar la contraseña.
- **MongoDB · catálogo en el explorador:** las bases se obtienen del catálogo disponible y cada base muestra una carpeta **Colecciones**; no se presentan colecciones como tablas ni se ofrecen acciones relacionales incompatibles.
- **MongoDB · explorador nativo:** permite filtro, proyección, ordenamiento, paginación, listado de índices y agregación en Extended JSON. Con una conexión de escritura, también permite vaciar una colección conservando sus índices o eliminarla.
- **Database DevOps · área de trabajo estable:** la tabla de cambios y sus casillas permanecen visibles junto a Migración, Rollback y Tres vías; el divisor se coloca después de mostrar la ventana para evitar que la selección desaparezca.
- **Diagramas ER · lectura rápida de relaciones:** PostgreSQL y Oracle cargan las claves foráneas del esquema con una consulta de catálogo por motor, evitando una llamada JDBC por cada tabla en diagramas grandes.
- **Diagramas ER · progreso visible:** la barra inferior informa la lectura de objetos, la generación por lotes y la carga de relaciones; el estado desaparece al terminar o cancelar.
- **Diagramas ER · navegación grande:** Ctrl+Inicio y Ctrl+Fin llevan al inicio o al final del lienzo, el botón central permite desplazarlo y el menú contextual ofrece centrarlo o volver al inicio sin añadir controles a la barra.
- **Database DevOps · selección visible:** la lista de cambios conserva un área mínima y un divisor inicial estable para que las tablas seleccionables no desaparezcan al abrir la pestaña.
- **Database DevOps · divisor resistente:** el selector de cambios se inicializa después de conocer el tamaño real de la ventana; una comparación asíncrona ya no puede dejar la lista oculta mientras los contadores muestran diferencias.
- **Consultas · resultados por pestaña:** al volver a una consulta, su resultado conserva la disponibilidad de acciones y recupera una selección inicial segura cuando corresponde; cambiar de pestaña ya no deja la cuadrícula activa en un estado inerte. Después de guardar una inserción y recargar el resultado, el modo de edición elegido se conserva para que las acciones de eliminar, modificar y guardar sigan disponibles.
- **Consultas · varias bases en el mismo script:** en MySQL, MariaDB y SQL Server puedes alternar bases del mismo servidor con `USE base;` y ejecutar el script completo. Las pestañas indican la base de sus resultados. Paginación, filtros, conteo y recarga conservan la base original. Si falla un `USE`, se detiene el script antes de ejecutar la siguiente sentencia. También puedes combinar tablas en un solo `SELECT` con nombres calificados (`base.tabla` en MySQL/MariaDB o `base.esquema.tabla` en SQL Server) según los permisos del servidor.
- **Consultas · diagnóstico legible:** el enlace de diagnóstico usa un icono vectorial estable en lugar de un carácter que podía aparecer como rectángulo según la fuente instalada.
- **Consultas · limpieza al cerrar:** los trabajadores de consulta, paginación, precarga y borradores se liberan al cerrar la pestaña o la aplicación.
- **Consultas · primera página sin duplicación:** una consulta inicial ya no vuelve a ejecutarse automáticamente para preparar la paginación; la siguiente página se carga bajo demanda, reduciendo bloqueos y lecturas duplicadas en resultados grandes.
- **Interfaz · iconografía consistente:** paginación, acciones de resultados, búsquedas, selectores de archivos y objetos de Database DevOps usan iconos vectoriales semánticos; se eliminaron glifos Unicode que podían renderizarse como cuadrados según la fuente.
- **Interfaz · explorador compacto:** el Explorador de objetos inicia con un ancho compacto y el separador sigue permitiendo ampliarlo manualmente cuando se necesita más espacio.
- **Catálogo · modos de lectura:** `MetadataCatalog.ReadOptions` distingue lecturas rápidas, adaptativas, completas, incrementales, bajo demanda y de snapshot. `FULL` recorre relaciones e índices incluso cuando el catálogo supera 200 tablas; `ADAPTIVE` conserva la ruta rápida para uso interactivo.
- **Catálogo · cobertura explícita:** cada snapshot distingue áreas completas, incompletas, no inspeccionadas, sin permisos y no soportadas; Database DevOps ya evita mostrar “Sin cambios” cuando las relaciones no fueron inspeccionadas.
- **Catálogo · particiones nativas:** MySQL/MariaDB, PostgreSQL y Oracle enumeran particiones visibles mediante sus catálogos nativos; la cobertura es parcial y no declara subparticiones ni pruebas de servidor real como terminadas.
- **Database DevOps · divisor resistente:** si una pestaña se abre antes de tener tamaño real y el selector de cambios queda colapsado, el divisor se recupera automáticamente sin interferir con un ajuste manual válido.
- **Copia de tablas multimotor:** la ventana adapta tipos JDBC y defaults al motor de destino, conserva reanudación por clave primaria y muestra advertencias cuando una definición no puede trasladarse sin riesgo.
- **Copia con políticas explícitas:** la ventana de copia permite `Estricta`, `Compatible` y `Mejor esfuerzo`. La política estricta detiene pérdidas semánticas; las otras registran traducciones y omisiones.
- **Reemplazo seguro:** las tablas existentes se mantienen intactas mientras se prepara el staging; el intercambio solo ocurre después de copiar la estructura y los datos.
- **Defaults por columna:** si el destino rechaza `updated_at`, `created_at` u otra columna, el reintento omite solamente ese default y conserva los demás; el modo sin defaults queda como último recurso para controladores que no informan la columna.
- **Resultados numéricos:** los campos enteros, decimales y de coma flotante se muestran alineados a la derecha para facilitar lectura y comparación.
- **Proyectos SQL · selección estable:** el árbol de proyectos permite seleccionar por ruta real aunque existan archivos internos antes que los scripts; la prueba ya no depende de una fila fija del árbol.
- **Fase 3 · diseño seguro:** las resoluciones explícitas se respetan en la vista previa y en `up.sql`; `metadata.json` conserva el origen elegido y los conflictos sin resolver siguen excluidos.
- **Fase 3.1 · diagramas ER:** el layout por alturas reales evita que las tarjetas se monten; la verificación cubre 901 tablas sin intersecciones.
- **Fase 3.2 · entrega y licenciamiento:** el centro de notificaciones, el detalle central de actualización, la licencia visible y la paleta clara/oscura ya están integrados. Los botones estándar y deshabilitados conservan contraste legible sin depender del hover.
- **Fase 4 · migraciones (iniciada):** el descubridor reconoce migraciones por carpeta y planas, valida dependencias, checksum, cancelación y rollback revisable.
- **Fase 4 · sandbox aislado:** `MigrationSandboxService` ejecuta `up.sql`, `verify.sql` y la limpieza opcional `down.sql` únicamente sobre una conexión marcada como aislada; el artefacto genera comprobaciones de tablas por motor y una verificación sin filas se considera fallida. Devuelve evidencia de producto, versión, huellas estructurales, progreso, cancelación y resultado de compensación. Una validación exitosa puede crear `approval.json`, ligado criptográficamente al artefacto y al entorno aislado; modificar cualquiera de esos datos invalida la aprobación. H2 y SQLite funcionan con destinos temporales locales; MySQL, MariaDB, PostgreSQL, SQL Server y Oracle tienen proveedores Docker Compose integrados, pendientes de ejecución real cuando Docker y `labs/.env` estén disponibles. Consulta [docs/MIGRATION_SANDBOX.md](docs/MIGRATION_SANDBOX.md).
- **Fase 4 · aprobación en despliegue:** los artefactos marcados por Database DevOps se rechazan antes de ejecutar si falta `approval.json`, si cambió su contenido o si el motor aprobado no coincide con el motor de destino. Las migraciones antiguas conservan compatibilidad.
- **Fase 4 · revisión final:** antes de aplicar se muestra una pantalla con destino, motor, migraciones pendientes y controles de aprobación; el despliegue requiere una acción explícita y registra el resultado en la auditoría local sin guardar SQL ni credenciales.
- **Fase 4 · promoción controlada:** la revisión exige seleccionar `laboratorio`, `staging` o `produccion`, conserva el identificador del perfil vinculado sin guardar secretos, bloquea ambientes cuyo perfil no está abierto y revalida el plan contra la conexión destino antes de ejecutar.
- **Fase 4 · políticas por ambiente:** producción exige aprobación de sandbox para cada migración pendiente y la confirmación escrita `PRODUCCION`; cualquier perfil o sesión destino en solo lectura queda bloqueado y un vínculo existente no puede cambiarse accidentalmente.
- **Fase 4 · sandbox real por motor:** H2 y SQLite usan destinos temporales locales; MySQL, MariaDB, PostgreSQL, SQL Server y Oracle pueden preparar un proyecto Docker Compose temporal con credenciales privadas generadas por el IDE, conexión JDBC aislada y limpieza automática. Si Docker no está disponible, la pantalla explica el bloqueo y no toca la base real.

### Verificación de esta entrega

La compilación dirigida de todas las fuentes con JDK 17 terminó correctamente y el JAR fue actualizado. `SandboxProvidersTest`, `MigrationEnvironmentPolicyTest`, `MigrationSandboxServiceTest` y `MigrationApprovalServiceTest` pasaron; las dos últimas ejecutaron H2 real en memoria y verificaron aislamiento, `verify.sql`, limpieza compensatoria, cancelación, creación de aprobación y rechazo tras modificar el artefacto. En esta sesión `build.ps1` no devolvió control durante la limpieza de `build/classes` bajo OneDrive, por lo que el paquete se regeneró con las clases verificadas. Docker no está instalado aquí; por eso la ejecución real de los laboratorios queda pendiente y no se presenta como prueba pasada.

La entrega de escritorio incluye el [instalador de Windows x64](dist/installer/AdisDB-setup.exe), el [ZIP portátil de Windows x64](dist/AdisDB-win64.zip), los paquetes de [Linux x64](dist/AdisDB-linux-x64.deb) y [Linux ARM64](dist/AdisDB-linux-arm64.deb) y los paquetes de [macOS Intel](dist/AdisDB-macos-x64.zip) y [macOS Apple Silicon](dist/AdisDB-macos-arm64.zip). El [manifiesto del canal estable](dist/update-manifest.json) identifica la versión y el SHA-256 de cada paquete. El [flujo de publicación](.github/workflows/publish.yml) actualiza también el enlace histórico de GitHub Releases con los mismos archivos.

### Lo que todavía falta

Siguen pendientes más versiones, ediciones y roles por motor, las pruebas de dependencias de objetos programables, la comparación documental de MongoDB, más operaciones de PostgreSQL y Oracle y la validación de despliegues en servidores de staging. [Estado de implementación](IMPLEMENTATION_STATUS.md)

### Revisar una migración desde MCP

Configura en tu cliente MCP un transporte local por entrada y salida estándar con este comando y la carpeta de una migración de prueba. El cliente debe admitir el protocolo 2025-11-25.

```text
java -jar nexodb-studio.jar --cli mcp migration-review POSTGRESQL /ruta/a/la/migracion
```

La herramienta `review_migration_artifact` recibe cero argumentos y devuelve el motor, la huella SHA-256, el número de sentencias por archivo y el resultado de la verificación de integridad de la aprobación. La revisión refleja los archivos leídos al iniciar. Reinicia el proceso para revisar otra carpeta o una edición. La auditoría local sale por el canal de errores sin contenido SQL, rutas ni identidades. [Prueba del protocolo](tools/verify-mcp-migration.py)

### Revisar un catálogo PostgreSQL desde MCP

Inicia un proceso por perfil, con una base explícita, una cuenta PostgreSQL de solo lectura y una lista de esquemas aprobados por el operador. Usa rutas absolutas para el perfil y el certificado raíz.

```sh
java -jar nexodb-studio.jar --cli mcp catalog-review /ruta/absoluta/perfil.json
```

```json
{
  "host": "db-staging.example.invalid",
  "port": 5432,
  "database": "inventario",
  "role": "catalog_reader",
  "schemas": ["productos"],
  "tlsRootCertificate": "/ruta/absoluta/ca.pem"
}
```

Configura `ADISDB_MCP_POSTGRES_DRIVER` con la ruta absoluta del JDBC de PostgreSQL y proporciona la contraseña al proceso mediante `ADISDB_MCP_POSTGRES_PASSWORD`. El perfil JSON contiene el alcance y el destino TLS. PostgreSQL verifica el nombre del servidor con `verify-full`.

`list_catalog_relations` devuelve los nombres de relaciones y columnas que la cuenta puede leer dentro de los esquemas autorizados. La instantánea se genera en una transacción de solo lectura al inicio. Reinicia el proceso al cambiar el perfil, los permisos o los esquemas. La herramienta se publica sin argumentos y la auditoría registra la operación y su resultado. [Prueba del catálogo](tools/verify-mcp-catalog.py) · [Transporte MCP](https://modelcontextprotocol.io/specification/2025-11-25/basic/transports)

## Comparar tablas o consultas

Abre **Comparación → Comparar tablas o consultas…**, selecciona los dos orígenes y asigna las columnas y la clave. Puedes guardar la receta o ejecutar la comparación. El resultado indica cuándo el límite dejó un lado incompleto. En ese caso se muestran los hallazgos confirmados y quedan sin determinar las ausencias que requieren leer el lado incompleto.

**Guardar informe HTML…** exporta la cobertura, los conteos y el número de cambios por columna. El HTML excluye consultas, claves y valores de fila. Las tareas programadas guardan el HTML junto al JSON, y la CLI permite elegir la ruta del HTML conservando la salida JSON habitual.

```bash
java -jar build/nexodb-studio.jar --cli compare receta.json --html comparacion.html
```

El código de salida `4` indica que se alcanzó un límite de lectura y que la comparación quedó parcial.

## Restaurar un respaldo SQL de AdisDB

En el explorador, elige **Respaldo SQL**, selecciona **Estructura y datos** y guarda el archivo. Para recuperarlo, abre **Importar / restaurar SQL** en una base vacía del mismo motor, elige el destino, revisa el archivo y confirma la importación. Si lo editas después de la revisión, vuelve a abrirlo para importar la nueva copia.

En MySQL y MariaDB, **Incluir tablas relacionadas por claves foráneas y disparadores** revisa la selección antes de exportar. La confirmación muestra las tablas adicionales del mismo esquema, incluidas las referencias transitivas de claves foráneas y los destinos de escrituras directas de los disparadores incluidos. Revisa por separado las lecturas realizadas por los disparadores, las dependencias de vistas y rutinas y las referencias a otros esquemas.

El formato lógico permite comprobar la restauración en una base separada. Los formatos físicos de SQL Server y los archivos de PostgreSQL que requieren comandos de cliente se restauran con sus herramientas nativas. Revisa la cobertura por motor en el [informe de implementación](IMPLEMENTATION_STATUS.md).

## Promover migraciones aprobadas

La CLI admite PostgreSQL, MySQL, MariaDB y SQL Server. SQLite se puede usar con un archivo desechable en el ambiente laboratorio. Cada carpeta versionada incluye `up.sql`, `down.sql`, `verify.sql`, `metadata.json` y `approval.json`. Revisa este conjunto con el sandbox antes de promoverlo.

El ambiente y el destino se obtienen de `ADISDB_PROMOTION_ENVIRONMENT`, `ADISDB_PROMOTION_HOST`, `ADISDB_PROMOTION_PORT` y `ADISDB_PROMOTION_DATABASE`. Las credenciales se leen de `ADISDB_PROMOTION_USER` y `ADISDB_PROMOTION_PASSWORD`. Usa una cuenta limitada a la base elegida y configura certificados verificables para el servidor. En GitHub configura por separado los ambientes `staging` y `produccion`, sus secretos, la rama permitida y sus revisores.

```bash
java -jar build/nexodb-studio.jar --cli migration plan POSTGRESQL migrations --require-approval
java -jar build/nexodb-studio.jar --cli migration review-target POSTGRESQL migrations staging db.example.com:5432/app
# Usa el campo review que devolvió la revisión aceptada.
java -jar build/nexodb-studio.jar --cli migration promote POSTGRESQL migrations staging db.example.com:5432/app APLICAR "$REVISION"
```

En el escritorio, selecciona la conexión y el ambiente en la revisión de despliegue. Pulsa **Revisar destino**, confirma el SQL y aplica. La revisión lee el catálogo y el historial sin escribir. Si cambia el esquema visible, la cuenta, el ambiente o el plan, AdisDB exige una revisión nueva antes de ejecutar la migración o crear el historial. En GitHub Actions, entrega la huella revisada en `target_review`.

La huella incluye las definiciones programables que expone cada motor, como rutinas, disparadores y eventos. Si el catálogo informa un objeto cuya definición requerida no está disponible, la revisión se bloquea. Usa una cuenta de despliegue con visibilidad sobre los objetos que la migración afecta.

La promoción a producción exige la confirmación `PRODUCCION`. El flujo manual **Promover migraciones de AdisDB** toma las migraciones aprobadas de `migrations/` en el commit que compila. Su recibo `promotion-result.json` registra el commit, el SHA-256 del JAR, las huellas de los artefactos y de sus aprobaciones, la revisión de destino y el resultado. `audit-log.properties` permite cotejar el identificador del intento. GitHub conserva esos dos archivos y el resultado usa campos que excluyen el SQL y las credenciales.

En GitHub Actions, **review** obtiene la huella `targetReview` sin ejecutar SQL de migración. **apply** exige esa huella y vuelve a comprobar el destino. **rehearsal** se ejecuta en el ambiente `staging` y crea un PostgreSQL desechable con TLS dentro del runner. Comprueba el flujo con una cuenta restringida, coteja los seis recibos con la auditoría y los conserva como artefacto. La base temporal se elimina al terminar el ensayo. La revisión y aplicación de migraciones de un proyecto usan el destino configurado en su ambiente.

La ejecución aplica `up.sql`, comprueba `verify.sql` en el destino y usa el historial para omitir versiones ya instaladas. En PostgreSQL y MariaDB puedes indicar un certificado de confianza con `ADISDB_PROMOTION_TLS_CA`. El flujo de GitHub admite el PEM como secreto `ADISDB_PROMOTION_TLS_CA_PEM` del ambiente para PostgreSQL, MariaDB, MySQL y SQL Server. Para MySQL y SQL Server, el ejecutor usa un almacén temporal de certificados exclusivo del proceso. Si el recibo indica `SIN_AUDITORIA`, `SIN_RECIBO`, `RESULTADO_PARCIAL` o `RESULTADO_INCIERTO`, comprueba la base y su historial antes de repetir la operación.

## Automatización Git por proyecto — 0.19.46

Desde **Git → Automatización del proyecto…** se generan de forma revisable `.gitignore`, `.gitattributes` para archivos grandes, una validación CI/CD de GitHub Actions, la plantilla de carpetas para migraciones/seeds/rollback/objetos y un snapshot seguro del espacio de trabajo. El mismo flujo revisa posibles secretos antes de preparar o confirmar cambios. No se hacen commits, pushes ni cambios de base de datos automáticamente. El detalle actualizado y la lista de pendientes están en [docs/reporte-estado-0.19.118.md](docs/reporte-estado-0.19.118.md).

## Administración específica por motor — 0.19.00

El panel **Herramientas avanzadas → Administración específica del motor** consulta capacidades propias de MySQL/MariaDB, PostgreSQL, SQL Server, Oracle, SQLite y H2 mediante una conexión auxiliar de solo lectura. Muestra versión, sesiones, límites, solo lectura, replicación, transacciones abiertas y bloqueos cuando el servidor y los permisos lo permiten. SQLite añade integridad del archivo y modo journal; SQL Server y PostgreSQL muestran solicitudes bloqueadas; Oracle informa objetos bloqueados y tablespaces cuando están autorizados. Las capacidades no autorizadas aparecen como informativas; no se ejecutan cambios automáticamente. Las acciones de cancelar consultas o cerrar sesiones permanecen en el monitor y requieren confirmación.

La recuperación tras cierre inesperado conserva además la hora del último punto de control y muestra una fila `CIERRE_INESPERADO` aunque no hubiera una tarea activa, sin guardar SQL, resultados ni credenciales.

## Respaldos cloud y restauración de prueba — 0.19.08

- **Herramientas avanzadas → Respaldos cloud y restauración de prueba** permite subir y descargar archivos SQL mediante HTTPS usando `PUT`/`GET`.
- Funciona con URLs prefirmadas de S3, Azure Blob o GCS y con gateways WebDAV que acepten esos métodos; también admite un token Bearer temporal.
- AdisDB envía y comprueba SHA-256, escribe primero en un archivo temporal y solo lo mueve al destino al terminar correctamente.
- La restauración de prueba analiza el SQL, cuenta sentencias y cambios destructivos y no ejecuta ninguna sentencia ni modifica una base.
- Las URL y credenciales cloud no se guardan en tareas, perfiles, manifiestos ni registros. La restauración real continúa haciéndose desde **Importar / restaurar SQL**, preferiblemente sobre una base aislada.

## Comparación y migraciones avanzadas — 0.18.99

- Las migraciones versionadas admiten dependencias declaradas con `-- depends: V1,V2`; AdisDB valida existencia, orden y ciclos antes de ejecutar.
- El panel muestra una previsualización del plan, los errores bloqueantes, advertencias de reversibilidad y el contenido de los scripts.
- Una migración puede tener un compañero `V1__descripcion.down.sql`; el botón **Revertir seleccionada** ejecuta ese rollback dentro de una transacción cuando el motor lo permite y retira la versión del historial para reaplicarla de forma segura.
- La comparación de datos mantiene lectura por streaming, claves compatibles, mapeo de columnas, generación de INSERT/UPDATE y script revisable sin cargar tablas completas en memoria.
- La comparación de esquemas conserva la vista previa y el guardado de scripts; los cambios destructivos no se ejecutan automáticamente.

## Actualización segura con respaldo y rollback — 0.18.98

- El actualizador de Windows valida el paquete antes de tocar la instalación y crea una copia temporal de la versión anterior.
- Si la copia o el arranque de la nueva versión falla, la instalación anterior se restaura automáticamente.
- El respaldo temporal solo se elimina después de iniciar correctamente la nueva versión; si hay un error, el paquete y el script quedan disponibles para reintentar.
- macOS conserva el mismo comportamiento de respaldo y restauración. Linux utiliza la sustitución controlada del paquete del sistema.
- La limpieza de compilación reintenta archivos bloqueados por sincronización o antivirus y muestra un diagnóstico claro si AdisDB sigue abierto.

## Publicación reproducible y verificada — 0.18.97

- `publish.ps1` ejecuta la compilación limpia, las pruebas automáticas, la generación de Windows/Linux/macOS/Android y la verificación final antes de dejar la entrega lista.
- El empaquetado y la verificación de Windows usan carpetas temporales separadas de OneDrive y las limpian al terminar. Para una entrega de prueba aislada, `installer.ps1 -BuildRoot <carpeta-de-compilación> -DistRoot <carpeta-de-entrega>` permite elegir ambos destinos.
- `tools/verify-release-artifacts.ps1` comprueba que todos los paquetes existan, que las versiones coincidan, que cada plataforma tenga SHA-256 válido y genera `dist/publication-report.json`.
- La publicación conserva un solo archivo vigente por plataforma (`AdisDB-win64.zip`, `AdisDB-linux-x64.deb`, `AdisDB-macos-arm64.zip`, etc.); la versión y el hash cambian únicamente en los manifiestos, por lo que las actualizaciones automáticas siguen funcionando sin acumular copias.
- Esta entrega no exige firma pública ni certificado. La firma queda fuera del flujo normal hasta que exista un certificado específico para aplicaciones.
- Android conserva su ciclo independiente en **0.18.33** para que los dispositivos con 0.18.32 reconozcan la actualización; el escritorio avanza a **0.18.97**.

### Publicación automática

El flujo `.github/workflows/publish.yml` se inicia al cambiar `VERSION` en `main`. También se puede lanzar desde **Actions → Publicar AdisDB → Run workflow** para repetir una entrega o elegir otro canal. Prepara un candidato con los nombres fijos por plataforma, valida versión y SHA-256, y ejecuta la matriz de escritorio y motores. Solo una matriz aprobada permite publicar y sincronizar los enlaces del canal. [Lista de entrega](docs/RELEASE_CHECKLIST.md)

El flujo no firma Windows ni macOS: esas firmas quedan excluidas hasta disponer de certificados públicos. Android mantiene su firma de actualización; por eso el repositorio debe tener los secretos `ADISDB_ANDROID_KEYSTORE_BASE64` y `ADISDB_ANDROID_SIGNING_PROPERTIES`.

Una publicación estable actualiza también el enlace histórico `releases/latest/download/update-manifest.json`. Para publicar los paquetes ya generados, sube la entrega completa a `main` y ejecuta **Publicar AdisDB** con `STABLE` y `prebuilt` activado. El flujo comprueba archivos y hashes, exige que el manifiesto esté accesible en `main`, publica la entrega de GitHub y contrasta el enlace histórico con el canal actual.

Antes de crear una etiqueta conviene comprobar localmente:

```powershell
./publish.ps1 -SkipTests
./tools/verify-release-artifacts.ps1
```

Si la verificación falla, el flujo se detiene y no publica paquetes incompletos ni un canal de actualización inconsistente.

## Entrega de producción verificable — 0.18.96

- El proceso de publicación comprueba la huella en los almacenes `CurrentUser\\My` y `LocalMachine\\My`, valida vigencia, clave privada, uso de firma de código y cadena de confianza.
- Cuando se configura un certificado, se firman y verifican el instalador de Windows, el lanzador principal y el lanzador de tareas; las firmas incluyen sello de tiempo.
- `dist/release-manifest.json` conserva el estado de cada firma, huellas, sellos de tiempo y SHA-256 sin exportar claves privadas ni contraseñas.
- `dist/security-manifest.json` sigue siendo la comprobación final multiplataforma. Sin certificado público, la entrega queda marcada explícitamente como compilación interna no firmada.
- Para una publicación confiable en Windows, configura `NEXODB_SIGN_CERT_THUMBPRINT` y ejecuta `./release.ps1 -RequireWindowsSigning`. El proceso se detiene si falta la firma o el sello de tiempo.

## Editor SQL dividido y espacios de trabajo avanzados — 0.18.95

- **Dividir editor** muestra una vista de referencia sincronizada junto al editor SQL activo para comparar consultas largas sin abrir otra aplicación.
- La vista secundaria es de solo lectura para evitar ediciones ambiguas; la pestaña principal conserva la edición, ejecución, autocompletado, historial y resultados.
- El estado de la división se guarda en el espacio de trabajo y se restaura al iniciar.
- Los espacios de trabajo guardan además el explorador, su ancho, la pestaña Conexiones/Objetos y la geometría de la ventana.
- El Centro de comandos (`Ctrl+Q`) también permite activar o cerrar la división del editor.

## Espacios de trabajo y credenciales de tareas — 0.18.93

- Guarda y restaura espacios de trabajo con nombre desde Preferencias: tamaño y estado del explorador, pestaña Conexiones/Objetos, posición de ventana y estado maximizado.
- Las pestañas SQL, consultas abiertas, rutas, cursores y borradores continúan restaurándose automáticamente sin ejecutar SQL al iniciar.
- Las tareas programadas usan primero la credencial cifrada exclusiva de la tarea y, para tareas antiguas sin esa copia, pueden reutilizar de forma segura la contraseña cifrada del perfil.
- El error `using password: NO` deja de producirse cuando el perfil tiene una credencial protegida disponible; si ninguna existe, el resultado indica claramente que debe editarse la tarea.

## Centro de comandos tipo Visual Studio — 0.18.92

- `Ctrl+Q` abre una paleta de comandos buscable para localizar rápidamente acciones de conexión, explorador, consultas, comparaciones, herramientas, tareas, monitor y ayuda.
- Las acciones se reutilizan directamente desde AdisDB; la paleta no ejecuta consultas ni procesos ocultos al abrirse.
- Enter ejecuta la opción seleccionada, doble clic también la ejecuta y Esc cierra la ventana.
- El cambio de tema ahora solo guarda la elección después de confirmar el reinicio: la aplicación no mezcla estilos ni cambia visualmente hasta volver a abrirse.

## Explorador compacto y reinicio seguro del tema — 0.18.91

- Conexiones y Objetos vuelven a mostrarse como pestañas superiores dentro del explorador, aprovechando mejor el ancho disponible.
- El explorador lateral plegable se conserva y no pierde su contenido ni las sesiones activas.
- Al cambiar el tema, AdisDB solicita reiniciar la aplicación para aplicar todos los estilos desde cero sin estados visuales mezclados.

## Estilo visual tipo Visual Studio — 0.18.90

- Paleta neutra clara/oscura con azul de acento, pestañas compactas y estados de selección más legibles.
- Menús, botones, barras y separadores más densos para aprovechar mejor el espacio de trabajo.
- El cambio es visual: se conservan las funciones, sesiones, consultas, resultados y credenciales protegidas.

## Barra de consulta despejada y tema en tiempo real — 0.18.89

- El estado de conexión y la base activa pasan a una franja inferior fija; la barra superior queda reservada para acciones de consulta.
- El cambio entre modo claro, oscuro y sistema actualiza inmediatamente colores personalizados del explorador, editor, estado de conexión y resultados sin reiniciar ni cerrar consultas.

## Explorador tipo Visual Studio y estabilidad de interfaz — 0.18.88

- Las pestañas **Conexiones** y **Objetos** se muestran verticalmente dentro del panel lateral, con comportamiento de explorador acoplado.
- El lateral conserva su pestaña compacta para abrirlo o cerrarlo y no interrumpe consultas, resultados ni sesiones.
- Se optimizó el árbol de objetos para catálogos grandes y las pestañas SQL ahora se desplazan en lugar de forzar un redibujado completo.

## Explorador lateral compacto — 0.18.87

- Conexiones y Objetos permanecen dentro del explorador lateral, sin ocupar un encabezado adicional.
- Un control vertical en el borde izquierdo permite expandir o colapsar el panel, dejando más espacio para el editor y los resultados.
- El control funciona con el ratón, `Ctrl+B` y el menú de preferencias; no cierra pestañas ni desconecta sesiones.

## Explorador plegable y resultados ampliados — 0.18.86

- El panel de conexiones y bases se puede ocultar o mostrar con el botón **Explorador** o `Ctrl+B`, sin cerrar consultas ni pestañas.
- Al estar oculto queda una barra compacta para recuperarlo, siguiendo el patrón del explorador de VS Code.
- **Expandir resultados** asigna más espacio vertical a la cuadrícula para revisar consultas grandes; se puede restaurar con el mismo botón.

## Ayuda contextual de SQL por motor — 0.18.85

- Al pasar el cursor sobre una palabra reservada, función u operador reconocido, el editor muestra una explicación breve, sintaxis y ejemplo.
- La ayuda se adapta al motor activo e incluye SQL común, MySQL/MariaDB, Oracle, SQLite y MongoDB (Atlas SQL/MQL).
- El catálogo funciona sin conexión y muestra el dominio de la documentación oficial como referencia, sin ejecutar consultas ni enviar el contenido del editor.
- Se conserva la mejora de autocompletado de tablas con coincidencias internas y límite de trabajo para evitar pausas al escribir.

## Búsqueda de tablas por cualquier parte del nombre — 0.18.84

- El autocompletado de tablas ya encuentra coincidencias internas: escribir `empresa` muestra `erp_empresas` aunque el nombre no comience por esa palabra.
- Las tablas que comienzan con el texto escrito siguen apareciendo primero, seguidas por las coincidencias internas más relevantes.
- La búsqueda de columnas, palabras SQL y alias conserva su comportamiento anterior.

## Navegación horizontal de resultados — 0.18.83

- `Inicio` y `Fin` saltan a la primera y última columna de la fila actual.
- `Ctrl+Inicio` y `Ctrl+Fin` conservan la navegación completa de la cuadrícula.
- La tecla `Fin` ya no provoca cargas de página involuntarias.

## Compilación de mantenimiento — 0.18.82

- Paquetes regenerados con el estado actual del proyecto para facilitar la actualización multiplataforma.

## Resultados independientes por pestaña SQL — 0.18.81

- Cada pestaña de consulta mantiene sus cuadrículas, mensajes y selección al navegar entre las demás pestañas.
- En MySQL y MariaDB, las asignaciones simples `SET @variable` se registran en Mensajes sin abrir pestañas adicionales.

## Búsqueda en el editor y variables de sesión SQL — 0.18.80

- Usa `Ctrl+F` para buscar palabras o frases en la consulta y pasar de una coincidencia a otra.
- Selecciona una palabra, número o frase para resaltar y contar sus repeticiones en el editor.
- En MySQL y MariaDB, puedes ejecutar asignaciones sencillas a variables de sesión `@variable` antes de una consulta de solo lectura.

## Permisos de administración más fiables — 0.18.79

- La autoridad de la cuenta conectada se comprueba con `SHOW GRANTS` y, cuando el servidor no expone correctamente `WITH GRANT OPTION` por JDBC, con `mysql.user.Grant_priv` y `Create_user_priv`.
- Se normalizan espacios y saltos de línea de las respuestas de MySQL/MariaDB para no marcar como inválida una cuenta administradora.
- La aplicación continúa respetando al servidor: solo se habilitan cambios globales cuando la cuenta realmente puede delegarlos.

## Edición de celdas y permisos más claros — 0.18.78

- Al entrar a una celda editable, su contenido queda seleccionado; escribir reemplaza el valor completo y las flechas permiten ajustar la posición manualmente.
- El editor de permisos informa por separado los permisos del usuario seleccionado y la autoridad real de la cuenta conectada.

## Corrección de permisos de usuarios — 0.18.77

- El editor de permisos distingue entre los privilegios del usuario seleccionado y los de la cuenta conectada que ejecutará el `GRANT` o `REVOKE`.
- Los ámbitos globales o por base se muestran como solo consulta cuando la cuenta conectada no tiene `GRANT OPTION` suficiente.
- El diálogo explica qué cuenta debe utilizarse y evita enviar una operación que el servidor rechazará con `Access denied`.

## Plataforma empresarial en ocho fases — 0.18.76

1. **Seguridad multiplataforma y publicación:** almacén nativo de secretos en Windows, macOS y Linux; validación obligatoria de firma cuando la publicación la exige y manifiesto de seguridad con hashes.
2. **Database DevOps:** migraciones `V<versión>__<descripción>.sql`, historial aplicado en la base, checksum contra cambios retroactivos, ejecución ordenada y creación directa desde una comparación de esquemas.
3. **Respaldos multimotor:** respaldo y restauración por streaming para MySQL/MariaDB, PostgreSQL, SQL Server, Oracle, SQLite y H2, también disponible en tareas programadas cuando el motor lo admite.
4. **Productividad del editor:** biblioteca de fragmentos SQL incluidos o personalizados y refactorización de identificadores que no altera cadenas ni comentarios.
5. **Perfilador del servidor:** el monitor acumula huellas SQL sin valores literales para ordenar consultas por tiempo, muestras, máximos y bloqueos, sin persistir el texto SQL.
6. **Linaje y documentación:** dependencias por claves foráneas, tabla navegable y exportación Markdown con diagrama Mermaid.
7. **Conectores de datos modernos:** Snowflake por JDBC oficial, Redis por RESP nativo y MongoDB mediante los controladores oficiales seleccionados por el usuario. Los exploradores NoSQL no guardan credenciales.
8. **Colaboración:** revisión aprobada/pendiente/cambios solicitados por migración, invalidación automática cuando cambia el checksum, analítica local agregada e informe de equipo sin SQL, datos ni secretos.

Todas las nuevas lecturas usan conexiones auxiliares o procesos en segundo plano cuando corresponde. Ninguna propuesta de migración, refactorización o revisión ejecuta SQL automáticamente.

## Seguridad multiplataforma y publicación verificable — 0.18.69

- Las contraseñas de conexiones, SSH, IA y tareas utilizan el almacén seguro nativo: DPAPI en Windows, Llavero en macOS y Secret Service/libsecret en Linux. Los secretos no se incorporan al perfil, a los comandos ni a los registros.
- Las credenciales DPAPI existentes conservan el mismo formato y continúan funcionando después de actualizar.
- La escritura del archivo DPAPI es atómica para evitar perder todas las credenciales si el equipo se apaga durante una actualización.
- `release.ps1 -RequireWindowsSigning` exige una firma Authenticode válida y con sello de tiempo tanto en el instalador como en el lanzador antes de aceptar una publicación.
- Cada entrega genera `security-manifest.json` con hashes y el estado verificable de firma, sin guardar certificados privados, PIN ni contraseñas.
- Las pruebas cubren los tres almacenes, comprueban que el secreto no aparece en argumentos de procesos y vuelven a recorrer toda la aplicación para detectar regresiones.

## Código e historial por archivo al estilo GitHub — 0.18.68

- Cada SQL abierto muestra su ruta y los accesos **Código** e **Historial** en la parte superior del editor.
- **Historial** abre una línea de tiempo exclusiva del archivo y conserva el seguimiento a través de cambios de nombre.
- Al elegir un commit y un archivo se puede alternar entre **Cambios**, con líneas agregadas y eliminadas coloreadas, y **Archivo completo**, que muestra exactamente el contenido guardado en esa versión con números de línea.
- El contenido histórico es de solo lectura y puede copiarse; consultar versiones anteriores no modifica el archivo actual ni ejecuta SQL.

## Credenciales cifradas exclusivas por tarea — 0.18.67

- Cada respaldo, reporte o script programado conserva su propia copia de la contraseña después de verificarla. La credencial queda separada del perfil y se protege con DPAPI en Windows, el Llavero en macOS o Secret Service/libsecret en Linux.
- El ejecutor interno y el ejecutor externo cargan la credencial por identificador de tarea, por lo que reiniciar o cerrar AdisDB ya no convierte una contraseña válida en `using password: NO`.
- El formulario deja el guardado seguro activado obligatoriamente en Windows. La contraseña no se incluye en comandos, registros, configuración de la tarea ni archivos de respaldo.
- Al editar una tarea se reutiliza su copia cifrada; solo se vuelve a pedir la clave cuando falta, cambia o el servidor la rechaza. Al eliminar la tarea también se elimina su secreto cifrado.
- El diagnóstico distingue ahora entre una contraseña rechazada y la ausencia total de contraseña, indicando exactamente cómo reparar las tareas creadas con versiones anteriores.

## Diferencias Git e historial completo por archivo — 0.18.67

- Al seleccionar un commit, **Historial Git** muestra la lista real de archivos agregados, modificados, eliminados o renombrados, junto con sus totales de líneas añadidas y quitadas.
- El archivo seleccionado abre su parche completo con líneas nuevas en verde, eliminadas en rojo, bloques de cambio resaltados y encabezados diferenciados, tanto en modo claro como oscuro.
- El nuevo botón **Historial del archivo** filtra todas las revisiones del SQL abierto y sigue sus cambios de nombre, mientras **Ver historial** conserva la vista global de ramas y fusiones.
- La lectura es informativa y segura: no ejecuta SQL, no modifica archivos y no ofrece acciones destructivas automáticas sobre commits anteriores.

## Columnas constantes generadas correctamente — 0.18.66

- El asistente de IA entiende peticiones como “crea una columna llamada `ice` con contenido 1” y genera la expresión SQL en el orden correcto: `1 AS ice`.
- Las instrucciones del generador distinguen explícitamente el valor de su alias y evitan producir formas invertidas como `'ice' AS 1`.
- La propuesta continúa siendo editable y nunca se ejecuta automáticamente; el usuario puede revisar la constante, su tipo y el nombre de la columna antes de abrirla en una consulta.

## Historial Git empresarial y legible — 0.18.66

- **Proyecto SQL › Historial Git** muestra ahora una tabla visual con columnas para ramas, fecha relativa, autor, mensaje y referencias, en lugar de una lista compacta de dos líneas.
- El grafo conserva líneas de colores para ramas y fusiones; los commits de fusión llevan una marca `M` y las ramas o etiquetas aparecen como distintivos de color.
- Cada autor tiene un identificador visual, el hash corto queda debajo del mensaje y la fecha exacta permanece disponible como ayuda contextual.
- Al seleccionar un commit se conserva el panel inferior con sus archivos y estadísticas. No se añadió un rollback destructivo de un clic: las operaciones que reescriben historial continúan realizándose conscientemente desde la consola Git.

## Contraseña inequívoca en respaldos programados — 0.18.65

- El formulario identifica el campo como **Contraseña del usuario de la base** y muestra el usuario concreto de la conexión. Esa es la clave de MySQL o MariaDB; no es la contraseña de Windows ni el nombre de la base seleccionada.
- Si el servidor respondió `Access denied`, AdisDB deja de reutilizar silenciosamente la credencial cifrada anterior: exige introducir nuevamente la clave actual y la comprueba en una conexión independiente antes de aceptar la tarea.
- La opción de ejecución con AdisDB cerrado continúa cifrando la clave con el usuario actual de Windows, sin incluirla en comandos, registros ni archivos de respaldo.
- Después de verificar y guardar una tarea se elimina el error anterior de la columna **Último resultado** y se muestra que la configuración y la credencial quedaron verificadas, evitando confundir un fallo antiguo con el estado actual.

## Tareas programadas y credenciales verificadas — 0.18.64

- Al guardar o editar una tarea, AdisDB abre primero una conexión independiente con la credencial elegida. Una contraseña antigua ya no puede quedar programada mientras la conexión principal funciona con otra mantenida en memoria.
- Después de una conexión exitosa, la credencial de sesión se sincroniza con el ejecutor interno sin mostrarla ni escribirla en registros. Para trabajar con AdisDB cerrado debe guardarse en el almacén seguro del sistema; el ejecutor externo disponible actualmente en Windows usa la misma cuenta del sistema operativo.
- Al cerrar con un respaldo activo, AdisDB distingue una cancelación del usuario de una interrupción por cierre. Con ejecutor externo activo, la tarea permanece habilitada y queda pendiente para reintentarse; sin ejecutor externo, la aplicación impide el cierre y explica cómo continuar.
- La ventana de resultado ofrece diagnósticos distintos para cancelación, entrega al ejecutor externo y rechazo real de credenciales.

## Formulario de conexión estable en macOS — 0.18.59

- Al escribir el nombre de una conexión y cambiar el motor, AdisDB conserva exactamente el nombre introducido por el usuario; las sugerencias como `MySQL local` solo cambian mientras el nombre siga siendo automático.
- Antes de procesar el cambio de motor se confirma cualquier composición de texto pendiente del sistema de entrada de macOS, evitando que el último fragmento escrito se pierda al abrir el selector.
- El formulario actualiza campos, puerto, controlador, TLS y URL sin ejecutar un `pack()` mientras el desplegable nativo está abierto. La ventana ya no se encoge, salta ni cambia de posición al elegir otro motor.
- La misma protección se aplica al seleccionar un archivo SQLite: el archivo solo propone un nombre cuando el usuario aún no ha escrito uno propio.

## Modelado avanzado y diccionario de datos — 0.18.58

- **Herramientas avanzadas › Diccionario de datos** reúne tablas, vistas, columnas, tipos, tamaños, valores predeterminados y comentarios del esquema seleccionado sin consultar filas ni definiciones SQL de las vistas.
- La carga inicial utiliza pocas lecturas de metadatos y funciona con esquemas grandes. Claves primarias, índices y relaciones se leen únicamente al seleccionar una tabla, evitando miles de llamadas innecesarias al servidor.
- El buscador encuentra coincidencias por tabla, columna, tipo y comentario. La ficha seleccionada muestra comentarios, nulabilidad, autoincremento, claves, columnas de índices y acciones `ON UPDATE` / `ON DELETE` de cada relación.
- Un doble clic abre la estructura real de la tabla y **Abrir en diagrama** continúa el modelado visual con el diseñador existente. Así, documentación, edición de estructura y diagrama permanecen conectados sin duplicar DDL.
- Las exportaciones Markdown y CSV completan los detalles en una conexión auxiliar, muestran progreso en el panel central de operaciones, se pueden cancelar y escriben el archivo de forma atómica. No exportan filas, contraseñas, parámetros ni SQL de las vistas.
- La interfaz funciona en modo oscuro e inglés, y el manual incorpora un capítulo paso a paso. Las pruebas reales verifican comentarios, PK, índices, claves foráneas, vistas, exportación completa y carga asíncrona.

## Paquetes Linux/macOS y actualización automática — 0.18.58

- El canal estable publica recursos distintos para Windows x64, Linux x64, Linux ARM64, macOS Intel y macOS Apple Silicon; cada instalación descarga únicamente el paquete de su sistema y arquitectura.
- Los paquetes Linux son `.deb` autocontenidos con Java 17; los paquetes macOS son aplicaciones `.app` autocontenidas con el runtime nativo correspondiente.
- Una copia instalada en `~/Applications/AdisDB.app` puede aplicar la actualización desde **Ayuda → Buscar actualizaciones**. AdisDB verifica HTTPS y SHA-256, espera el cierre, conserva temporalmente la aplicación anterior, instala la nueva y vuelve a abrirla.
- El reemplazo no toca `~/Library/Application Support/AdisDB`: conexiones, licencia, preferencias, borradores y espacios recuperables permanecen intactos.
- Si la aplicación está en una carpeta protegida o macOS no permite reemplazarla, AdisDB abre el ZIP verificado para completar la instalación manualmente. Los paquetes continúan sin firma Developer ID ni notarización mientras el distribuidor no disponga de esos certificados vigentes.

## Monitor histórico, deadlocks y replicación — 0.18.57

- El monitor del servidor incorpora pestañas separadas para **Sesiones**, **Bloqueos y deadlocks**, **Replicación** e **Historial**, sin reemplazar los controles existentes para filtrar, cancelar consultas o cerrar sesiones.
- MySQL y MariaDB enriquecen la lista de procesos con sus esperas reales mediante `performance_schema` y conservan un respaldo compatible con servidores anteriores. PostgreSQL, SQL Server y Oracle mantienen sus grafos nativos de bloqueo.
- AdisDB distingue una cadena de espera de un ciclo de deadlock, muestra las sesiones implicadas y recomienda revisar primero la transacción bloqueadora. Las acciones administrativas continúan requiriendo permiso del servidor y confirmación.
- El estado de replicación se consulta en modo informativo para MySQL/MariaDB, PostgreSQL, SQL Server y Oracle. Una cuenta sin privilegios no bloquea el resto del monitor: se muestra la limitación y las sesiones continúan disponibles.
- El historial conserva hasta siete días y mil muestras agregadas por perfil, sustituyendo refrescos consecutivos muy cercanos. Solo guarda cantidades, duración máxima, retraso y estado: nunca SQL, usuarios, identificadores de sesión, bases, parámetros, datos ni credenciales.
- Las nuevas pruebas verifican ciclos y falsas alarmas, consultas por motor, respaldo de esperas MySQL, aislamiento del historial por perfil y ausencia de campos sensibles.

## Calidad, enmascaramiento y datos de prueba — 0.18.56

- **Herramientas avanzadas › Calidad, enmascaramiento y datos de prueba** abre un espacio de trabajo con tres recorridos independientes y una selección explícita de tabla.
- **Calidad y perfil** calcula filas, valores `NULL`, cadenas vacías, valores distintos, mínimos, máximos y longitud máxima. Se ejecuta en una conexión auxiliar de solo lectura, tiene límite de tiempo por medición y no ocupa la conexión principal.
- **Enmascaramiento** ofrece reglas para conservar, establecer `NULL`, fijar un valor, generar un hash determinista y anonimizar correos, teléfonos o nombres. La vista previa compara el valor actual y el nuevo antes de permitir cualquier escritura.
- AdisDB exige una clave primaria completa, impide modificar claves primarias, columnas automáticas o generadas, valida nulabilidad, tipo y longitud, y actualiza únicamente las filas revisadas. Si una fila ya no coincide o aparece un error, revierte toda la operación.
- **Datos de prueba** genera una cuadrícula editable antes de insertar. Omite columnas autoincrementales, generadas y con valor predeterminado para que sea el servidor quien aplique sus reglas; la inserción completa se confirma o revierte como una sola transacción.
- Las operaciones de escritura se bloquean si existe una transacción manual pendiente, requieren confirmación y licencia/prueba vigente, y dejan una entrada segura en la auditoría sin guardar valores ni SQL.
- El manual incorporado documenta el flujo con ejemplos. Las pruebas reales cubren perfilado, anonimización determinista, recorte seguro, protección por clave, inserciones con identificadores únicos, reversión y la interfaz en modo oscuro.

## Ejecutor externo y respaldos verificables — 0.18.55

- El paquete de Windows incorpora `AdisDB Tasks.exe`, un ejecutor independiente y sin ventana que revisa las tareas vencidas sin abrir la interfaz principal.
- Desde **Tareas programadas** se puede activar o retirar su integración con el Programador de tareas de Windows y solicitar una comprobación inmediata. Comprueba cada minuto si llegó la hora exacta de una tarea, con la misma cuenta del usuario y sin colocar contraseñas en argumentos ni archivos de tareas.
- **Programar migración…** abre una receta guardada, comprueba las dos conexiones y muestra las tablas que se autorizarán. La comparación y la copia de filas faltantes admiten recurrencia. La creación de tablas se ejecuta una sola vez.
- El agente y la aplicación comparten un bloqueo de proceso. Si coinciden en el mismo horario, solo uno ejecuta el trabajo; las modificaciones de tareas se rechazan de forma segura mientras otra instancia las procesa.
- Cada respaldo programado crea un manifiesto lateral con versión, motor, base, filas, tamaño y SHA-256. **Verificar respaldo** detecta archivos incompletos o modificados antes de restaurarlos.
- La tarea permite conservar de 1 a 1.000 versiones, o todas con 0. La limpieza utiliza un prefijo estable derivado del identificador de la tarea y nunca elimina archivos de otra tarea ni el respaldo recién creado.
- El ejecutor comparte el almacén de contraseñas DPAPI y aplica la misma prueba de 15 días o licencia activa. El manual explica activación, ejecución, retención y verificación.
- Las pruebas cubren alteración de archivos, retención, bloqueos entre procesos, argumentos seguros del sistema, ejecución sin interfaz, licencia compartida y controles en modo oscuro.

## Proyectos SQL, Git y control de cambios — 0.18.54

- **Archivo › Nuevo proyecto SQL** crea un espacio organizado para scripts, y **Abrir proyecto SQL** recupera un proyecto existente sin ejecutar su contenido.
- El explorador del proyecto permite crear carpetas y archivos SQL, renombrar, eliminar archivos locales y abrir un script en el editor principal. Los guardados son atómicos y avisan si otro programa modificó el archivo antes de sobrescribirlo.
- Cada proyecto puede inicializar su propio repositorio Git. Desde AdisDB se puede preparar un archivo o todos los cambios, retirar un archivo del área preparada, configurar una identidad local y crear commits descriptivos.
- Las pestañas **Cambios Git** e **Historial Git** muestran diferencias y hasta cien commits sin almacenar credenciales ni ejecutar SQL. Las rutas se validan para impedir salir de la carpeta del proyecto o modificar la carpeta interna de Git.
- El manual integrado incluye un capítulo completo con organización recomendada, flujo editar → guardar → revisar → preparar → commit y la diferencia entre historial Git y respaldo de datos.
- Se conservan la prueba de 15 días por instalación y la activación obligatoria después del vencimiento. Las pruebas automatizadas verifican licencia, rutas seguras, Git real, guardado, modo oscuro y apertura en el editor SQL.

## JOIN visual, recarga estable, prueba de 15 días y comparación por streaming — 0.18.53

- En el constructor visual, una línea JOIN se selecciona con clic, se edita con doble clic y ofrece con clic derecho el tipo compatible con el motor, cambio de columnas, eliminación de una condición o de todo el JOIN.
- **Actualizar** concilia los metadatos sin vaciar el lienzo: conserva tarjetas, posiciones, tamaños, colores, alias, columnas elegidas y relaciones que continúan siendo válidas.
- Cada instalación puede utilizarse durante 15 días desde el primer arranque sin licencia. El vencimiento persiste entre actualizaciones y controla retrocesos del reloj.
- La comparación avanzada fusiona filas ordenadas por clave a medida que llegan, puede cancelarse desde el panel de operaciones y evita conservar ambas tablas completas en memoria. Se verificó con 25.005 filas.

## Migración y comparación avanzada 1A — 0.18.52

- **Comparar datos** incorpora **Mapear columnas y claves** por tabla. Permite relacionar columnas con nombres diferentes, excluir campos y elegir una clave simple o compuesta aunque las claves primarias del origen y destino no tengan el mismo nombre.
- El mapeo propone coincidencias exactas y también nombres equivalentes que solo difieren en guiones o separadores. Antes de guardar valida que ninguna columna destino se utilice dos veces y que exista al menos una clave.
- La comparación usa los valores de las claves, no sus etiquetas, por lo que `id` en origen puede corresponder correctamente con `codigo` en destino. La vista previa genera `INSERT` y `UPDATE` usando los nombres reales del destino.
- No se ejecutan cambios automáticamente: el script continúa abriéndose en el editor o guardándose como archivo para revisión. Si no se configura un mapeo, se conserva íntegramente el comportamiento automático anterior.
- Después de una conexión exitosa, AdisDB cambia automáticamente de **Conexiones** a **Objetos** para mostrar inmediatamente las bases y objetos de la instancia activa. Una conexión cancelada o fallida no cambia la pestaña.
- El manual y los componentes comunes mejoran el contraste del modo oscuro: artículos, ejemplos, diagramas, formularios, tablas, listas y mensajes toman sus colores del tema activo y se actualizan al cambiar la apariencia.
- Se añadió una prueba real con dos bases aisladas, columnas renombradas, una fila faltante, una adicional y una modificada. El APK Android 0.18.25 se reconstruye y firma junto con esta entrega; la comparación avanzada de datos continúa siendo una herramienta de escritorio.

## Manual detallado y observabilidad mejorada — 0.18.51

- El manual integrado ahora documenta cada área de AdisDB con pasos, ejemplos, recomendaciones e ilustraciones: conexiones y SSH, editor SQL, edición de resultados, estructura de tablas, relaciones, comparación de esquemas, comparación de datos, diseñador de diagramas, reportes, usuarios, monitor, auditoría, recuperación e IA.
- La comparación de esquemas explica el recorrido conexión → base → objetos → diferencias → script DDL, y la comparación de datos explica selección de tablas, claves, límites, diferencias y sincronización segura.
- El monitor permite buscar y filtrar sesiones activas, inactivas, bloqueadas o lentas, ajustar el umbral y consultar un diagnóstico detallado sin exponer SQL por defecto.
- La auditoría local permite buscar, filtrar por resultado y exportar un CSV seguro que nunca contiene datos, SQL, parámetros ni contraseñas.
- El diagnóstico de lentitud es interactivo: al pulsarlo muestra hallazgos y acciones recomendadas. La recuperación identifica la conexión/base afectada y aclara qué contenido se restaura de forma segura.

## Monitor, recuperación, diagnóstico, auditoría y manual — 0.18.50

- El nuevo **Monitor de sesiones y bloqueos** muestra conexiones, consultas activas, sesiones inactivas, transacciones abiertas, bloqueadores, esperas y duración. El SQL permanece oculto hasta que el usuario decide mostrarlo. Puede cancelar consultas o cerrar sesiones únicamente tras confirmar y si el servidor concede permisos.
- MySQL/MariaDB, PostgreSQL, SQL Server, Oracle y H2 disponen de consultas de monitorización propias. Sin privilegios administrativos el panel conserva el modo informativo y explica la limitación, sin inmovilizar la interfaz.
- El monitor alerta sobre bloqueos prolongados y posibles límites alcanzados, se actualiza automáticamente con intervalo configurable y utiliza una conexión auxiliar para no ocupar la conexión principal.
- La **recuperación del espacio de trabajo** marca cierres inesperados, restaura los borradores SQL existentes y presenta las tareas que quedaron interrumpidas. No vuelve a ejecutar operaciones ni conserva filas, contraseñas o datos sensibles.
- Cada resultado incorpora un **diagnóstico automático de lentitud** que separa servidor/red, transferencia, metadatos e interfaz, y recomienda revisar planes, índices, bloqueos, filtros o tamaño de página según la evidencia observada.
- El planificador incorpora **límites adaptativos**: reduce la concurrencia después de errores, tiempos agotados o presión de memoria, y la recupera gradualmente tras operaciones rápidas. El límite efectivo se ve en el panel central.
- La nueva **auditoría local segura** registra acciones estructurales y administrativas, resultado, conexión y una huella irreversible. Nunca guarda SQL, parámetros, valores, direcciones JDBC, credenciales ni resultados.
- **Ayuda › Manual de uso** o F1 abre un manual sin conexión, con índice, buscador, instrucciones paso a paso, consejos e ilustraciones para conexiones, SSH, consultas, edición, filtros, exportación, estructura, reportes, permisos, monitor, rendimiento, IA, seguridad y actualizaciones.
- El explorador de objetos reconoce `TABLE`, `BASE TABLE`, `SYSTEM TABLE`, vistas y tablas temporales. Si un controlador filtra incorrectamente los metadatos, usa una lectura sin filtro y un respaldo de `information_schema` en MySQL/MariaDB, corrigiendo bases donde `SHOW TABLES` mostraba objetos pero el árbol aparecía vacío.

## Prioridades y protección por conexión — 0.18.49

- El planificador distingue operaciones **interactivas**, de **segundo plano** y **especulativas**. Consultas y recargas solicitadas por el usuario avanzan antes que conteos, exportaciones o precargas que todavía esperan turno.
- Al iniciar una operación interactiva se cancelan automáticamente las precargas obsoletas de la misma conexión. Las operaciones que ya terminaron o pertenecen a otra conexión no se alteran.
- Además del límite global, el panel permite definir de una a cuatro operaciones simultáneas por conexión. Una exportación de una instancia ya no puede ocupar todos los espacios disponibles ni frenar el trabajo en otra instancia.
- La tabla central muestra prioridad y posición real en la cola. Cuando se libera un espacio, el siguiente trabajo elegible se selecciona por prioridad y después por orden de llegada.
- Los límites global, por conexión y de tiempo se guardan juntos. Las pruebas cubren competencia entre conexiones, liberación de espacios, preferencia interactiva y cancelación de trabajo especulativo.

## Control de operaciones en segundo plano — 0.18.48

- El nuevo panel **Operaciones en segundo plano**, disponible desde la barra superior y Herramientas avanzadas, reúne consultas, conteos, exportaciones, reportes, recargas y precargas. Muestra conexión, estado, inicio, tiempo transcurrido, progreso y un detalle breve.
- Cada tarea se puede cancelar individualmente. Las lecturas seguras ofrecen **Reintentar**; las sentencias SQL no se repiten automáticamente para impedir que una escritura incierta se ejecute dos veces.
- El panel permite configurar entre una y ocho operaciones simultáneas y un tiempo máximo global. El exceso permanece en espera sin saturar el servidor y los límites se conservan para el siguiente inicio.
- La pérdida y recuperación de una conexión principal o auxiliar queda visible como una operación. AdisDB informa si se restableció o falló sin repetir sentencias ni ocultar la interrupción de una transacción.
- El historial conserva como máximo cien estados durante la sesión. No guarda SQL, parámetros, valores devueltos, rutas JDBC, contraseñas, tokens ni otros secretos.
- Las exportaciones incrementales y los reportes muestran su avance dentro del registro común; al cerrar la pestaña se cancelan también sus tareas y conexiones auxiliares.

## Precarga adaptativa y lecturas auxiliares — 0.18.47

- La página siguiente y la anterior se precargan discretamente cuando la consulta, la memoria y la latencia lo permiten. Volver o avanzar suele ser inmediato sin conservar resultados ilimitados en memoria.
- La caché se ajusta entre dos y cuatro páginas según la memoria disponible. Cambiar filtros, orden, tamaño de página o consulta cancela cualquier precarga obsoleta y descarta sus cursores.
- Conteos, exportaciones completas, recargas para Reportería y lectura de metadatos usan conexiones auxiliares de solo lectura. La conexión principal queda libre para continuar trabajando y las credenciales permanecen dentro de la conexión segura existente.
- Las acciones solicitadas por el usuario tienen prioridad: navegar, recargar, contar manualmente o exportar cancela el trabajo especulativo. El grupo auxiliar está limitado a dos conexiones reutilizables y aplica esperas máximas para no dejar tareas detenidas indefinidamente.
- Los encabezados muestran juntos, en su extremo derecho, el icono de orden ascendente/descendente y el icono de filtro. El área del título continúa seleccionando la columna sin modificar el orden.
- Al cerrar una consulta se cancelan sus conteos, exportaciones, recargas y precargas. Las pruebas verifican reutilización y límite del grupo de conexiones, cancelación por prioridad, recuperación de páginas, filtros, edición, JOIN y exportación incremental.

## Conteo asíncrono y navegación avanzada — 0.18.46

- El total exacto se calcula en segundo plano sin inmovilizar la interfaz. Mientras no se conoce, el pie muestra una estimación conservadora de **al menos** las filas alcanzadas.
- Los `SELECT` sencillos se cuentan automáticamente. Las consultas con agrupaciones, valores distintos, uniones o límites solicitan confirmación antes del conteo costoso, aplican un límite de 20 segundos y permiten cancelar la operación.
- La navegación incorpora primera y última página, además de un campo para escribir directamente el número de página. Los controles se actualizan con el total, el rango y el número real de páginas.
- La última página usa el orden inverso de una clave estable y recupera únicamente las filas finales necesarias. Si la consulta no posee una clave u orden seguro, conserva automáticamente la ruta compatible por `OFFSET`.
- Los saltos directos a páginas muy profundas advierten cuando todavía no existe un cursor eficiente. Cambiar filtros, orden o datos invalida el total anterior para impedir que se muestre información desactualizada.
- Las pruebas verifican conteos exactos con parámetros, cancelación disponible, navegación inicial/final/directa, última página por clave inversa y los respaldos seguros entre dialectos.

## Paginación por clave para páginas profundas — 0.18.45

- Cuando el resultado posee una clave primaria y un orden seguro, las páginas siguientes se solicitan desde los valores de la última fila recibida. La base ya no necesita recorrer todas las filas anteriores con un `OFFSET` cada vez mayor.
- El orden elegido en los encabezados se conserva y la clave primaria se agrega como desempate estable. Se admiten claves compuestas y combinaciones ascendentes y descendentes sin duplicar ni omitir registros con valores repetidos.
- AdisDB conserva cursores ligeros por página para regresar a páginas anteriores, mientras la caché de datos continúa limitada a las tres páginas recientes.
- El pie del resultado muestra **clave** cuando la página se obtuvo mediante este método. Los filtros y el orden global aplicados en el servidor generan un cursor nuevo desde la primera página.
- Las consultas con `LIMIT`, `TOP`, `OFFSET` o `FETCH` propios, expresiones de orden complejas, columnas ambiguas, claves nulas o motores sin soporte conservan automáticamente la paginación anterior. Nunca se modifica una consulta cuando no puede demostrarse que el cambio sea seguro.
- Las pruebas verifican cursores parametrizados, filtros preparados, claves ascendentes y descendentes, cambios concurrentes entre páginas, navegación visual y retorno seguro a `OFFSET`.

## Exportación incremental y prefijos SQL — 0.18.44

- Las exportaciones de resultados virtuales vuelven a ejecutar de forma segura el `SELECT` completo y escriben cada fila directamente al archivo. Ya no se limitan a la página visible ni necesitan cargar todo el resultado en memoria.
- CSV, TSV, TXT, JSON, XML, HTML, SQL y Excel se generan incrementalmente. Se conservan los filtros, el orden y los parámetros preparados activos; la barra de estado informa las filas procesadas y la operación se puede cancelar.
- El archivo se construye primero en una ubicación temporal y solo reemplaza al destino cuando termina correctamente. Si la base, el disco o el usuario interrumpen el proceso, se elimina el temporal y se conserva intacto cualquier archivo anterior.
- La exportación directa de una tabla usa `0 = todas` como valor predeterminado y también transmite las filas por bloques, por lo que admite volúmenes grandes sin agotar la memoria.
- Cuando una consulta usa un alias, el autocompletado inserta automáticamente el prefijo, por ejemplo `v.id_empresa`. Si participan varias tablas, la ventana identifica cada sugerencia con su tabla y alias para elegir la columna correcta.
- En la revisión en desarrollo, el menú contextual **Inspeccionar SQL…** indica la línea y columna de referencias ambiguas, nombres ausentes y comparaciones con tipos incompatibles en los casos comprobables. **Ir a la incidencia** selecciona la referencia. Las consultas correlacionadas y los alias de `ORDER BY` comparten las reglas de alcance del autocompletado. [Estado del editor](IMPLEMENTATION_STATUS.md#editor-sql--siguiente-entrega-en-desarrollo)
- En una compilación de desarrollo, usa **clic derecho → Inspeccionar SQL…** para revisar la selección o la pestaña completa. En la lista de incidencias, **Ir a la incidencia** o el doble clic seleccionan el identificador. La revisión usa metadatos de lectura y analiza localmente las CTE y subconsultas con columnas explícitas.
- Las pruebas verifican 25.005 filas más allá de la primera página, parámetros preparados, progreso, recuperación atómica ante errores y selección de alias entre varias tablas.

## Filtros y orden global en resultados virtuales — 0.18.43

- El buscador general y los filtros de cada columna ya no trabajan solamente con la página visible: se ejecutan en la base de datos sobre el resultado completo y regresan a la primera página con las coincidencias reales.
- El orden ascendente o descendente de una o varias columnas también se aplica al conjunto completo antes de paginar. Al cambiar de página se conserva exactamente el filtro y el orden activos.
- Los valores del usuario se envían como parámetros preparados, sin concatenarlos al SQL. Se escapan correctamente los comodines de `LIKE` y se respetan filtros numéricos, texto, `NULL`, vacío y combinaciones `AND`/`OR`.
- Una espera breve de 350 ms agrupa lo escrito antes de consultar, evita solicitudes por cada tecla e invalida la caché anterior solamente cuando cambia la vista.
- Las consultas pequeñas conservan el filtrado local inmediato. Las formas que no se pueden envolver con seguridad mantienen la ruta compatible y editable sin alterar el SQL original.
- Las pruebas verifican búsquedas fuera de la página cargada, rangos numéricos, orden global, parámetros hostiles y compatibilidad con los dialectos soportados.

## Carga virtual de resultados — 0.18.42

- Las consultas `SELECT` grandes ya no conservan todas sus filas en memoria cuando se desactiva **Limitar filas**: comienzan con una página de 1.000 registros y solicitan las siguientes bajo demanda.
- Al llegar al final de la cuadrícula con la rueda, las flechas, `Page Down` o `End`, se carga automáticamente la página siguiente. Las flechas compactas de navegación continúan disponibles.
- Se mantienen en una caché acotada únicamente las tres páginas más recientes. Volver a una de ellas es inmediato y **Recargar** siempre invalida la caché para consultar datos actuales.
- MySQL, MariaDB, PostgreSQL, SQLite y H2 usan `LIMIT/OFFSET` en el servidor. SQL Server y Oracle usan `OFFSET/FETCH` cuando la consulta posee un `ORDER BY` seguro; los casos con límites explícitos conservan una ruta compatible.
- La paginación conserva la identidad editable, filtros, referencias y seguridad de la consulta. Las pruebas verifican 2.505 filas sin saltos ni duplicados, la carga automática y la reutilización de páginas.

## Actualización que conserva la versión instalada — 0.18.41

- La versión mostrada por la aplicación y utilizada para buscar actualizaciones ya no está escrita manualmente en el código: la compilación la genera siempre desde el archivo único `VERSION`.
- El JAR incorpora esa versión como recurso y como atributo de su manifiesto. La compilación se detiene si `VERSION` no es válido y las pruebas abren el JAR final para comprobar que sus tres valores coincidan.
- Se corrige el ciclo de 0.18.40 que instalaba los archivos nuevos pero continuaba identificándose como 0.18.39, por lo que volvía a ofrecer la misma actualización al reiniciar.

## Diagnóstico de rendimiento por etapas — 0.18.40

- Cada consulta mide por separado el tiempo de respuesta del servidor/red, la lectura y conversión de filas, la preparación de metadatos para edición segura y la construcción de la cuadrícula.
- El pie del resultado muestra el desglose junto al tiempo total; al mantener el puntero sobre él explica cada etapa. Así se puede distinguir una consulta lenta de una transferencia grande o una interfaz que tarda en dibujar los datos.
- La medición se conserva al paginar, recargar, editar, exportar o reutilizar el resultado en Reportería, sin alterar el tiempo total compatible con el historial existente.
- Esta instrumentación es la base de la siguiente mejora de rendimiento: carga virtual de resultados y diagnóstico de operaciones activas.

## Inserción visual, relaciones directas y actividad fluida — 0.18.39

- Los resultados editables muestran siempre una última fila de inserción, incluso cuando la consulta no devuelve registros. También se incorporó un botón **Nueva fila** visible; la fila auxiliar no cuenta como dato ni se copia o exporta.
- Las columnas `AUTO_INCREMENT` se muestran como `(AUTO)`, no admiten escritura manual y se omiten del `INSERT`, de modo que el servidor genera identificadores únicos. Las tablas nuevas crean su `id` autonumérico de forma predeterminada cuando el motor lo admite.
- Los `ENUM` de MySQL/MariaDB se editan mediante una lista desplegable con sus valores reales y la opción de conservar el valor predeterminado.
- Las claves foráneas abren directamente la vista de la tabla relacionada: con valor muestran únicamente la coincidencia exacta; con `NULL` o vacío muestran los registros disponibles para consultar o seleccionar.
- Las barras de actividad de consultas y operaciones generales usan animación basada en tiempo para mantener un movimiento continuo. MySQL reutiliza además sentencias preparadas y estado de sesión para reducir trabajo repetido.

## Actualización real de datos en Reportería — 0.18.38

- **Actualizar datos** vuelve a ejecutar únicamente el `SELECT` que originó el resultado elegido; ya no se limita a reconstruir la lista con la copia anterior.
- La cuadrícula original y la vista previa del reporte reciben las filas nuevas inmediatamente, respetando la página y el límite activos.
- El diseño se conserva: orientación, títulos, anchos, agrupaciones, totales y objetos no se reinician al actualizar.
- Si la consulta fue cerrada, cambió de base o tiene cambios pendientes, se muestra el motivo y no se reemplaza silenciosamente el reporte.

## Conexiones mediante túnel SSH — 0.18.37

- La ventana de conexión incorpora una pestaña **SSH** para llegar a bases de datos que no exponen su puerto directamente.
- Admite autenticación SSH por contraseña o clave privada con frase de clave opcional.
- El puerto local puede asignarse automáticamente; también incluye tiempo de espera, keep-alive y verificación mediante `known_hosts`.
- La contraseña o frase SSH se protege por separado con el almacén seguro nativo del sistema y nunca se guarda dentro del perfil de conexión.
- El túnel se abre antes de JDBC, conserva SSL/TLS de la base de datos y se cierra automáticamente al desconectar.

## Impresión horizontal fiel a la vista previa — 0.18.36

- La orientación del reporte se envía ahora a la impresora como una propiedad real del trabajo de impresión.
- Al elegir **Horizontal**, tanto una impresora física como **Microsoft Print to PDF** reciben una página A4 apaisada, sin girar el contenido dentro de una hoja vertical.
- La orientación elegida en el cuadro de impresión también se respeta al generar el trabajo final.

## Lenguaje natural y edición de ENUM/SET — 0.18.35

- En **Asistente de IA → Generar consulta** se escribe directamente lo que se necesita en lenguaje natural. Antes de enviar, AdisDB toma la conexión y la base seleccionadas en ese momento, lee únicamente metadatos y prepara un contexto limitado con tablas, vistas, columnas, claves e índices relevantes para que el proveedor genere SQL del dialecto correcto.
- Si se cambia de conexión, base o descripción, el contexto anterior se invalida y se actualiza automáticamente al generar. La pestaña de SQL queda como referencia opcional; en los modos de optimización continúa siendo el SQL de entrada. La propuesta nunca se ejecuta automáticamente: primero se muestra para revisión y puede abrirse en una consulta nueva.
- Al modificar una columna `ENUM` o `SET` en una tabla MySQL/MariaDB existente, el botón **Modificar**, el doble clic y el menú contextual abren una ventana para agregar, reemplazar, eliminar, subir y bajar valores. AdisDB interpreta correctamente comas, comillas y barras existentes, conserva el borrador y genera la definición segura solo al guardar la estructura.

## Diseñador visual de tablas — 0.18.34

- **Nueva tabla** crea la tabla directamente y, cuando finaliza, la incorpora al diagrama y actualiza el explorador de objetos y el autocompletado.
- La cuadrícula muestra tipos de datos propios de MySQL/MariaDB, PostgreSQL, SQL Server, Oracle, SQLite y H2. Incluye clave primaria, nulos, autoincremento, `UNSIGNED`, valor predeterminado y collation.
- Un panel lateral permite configurar las propiedades avanzadas admitidas por el motor: `ZEROFILL`, binario, `ON UPDATE CURRENT_TIMESTAMP`, charset, comentario, columna generada, expresión e invisibilidad. Para `ENUM` y `SET` incluye un editor para agregar, reemplazar, eliminar y reordenar valores sin escribir manualmente las comillas. La vista previa SQL se actualiza antes de crear.
- Si el servidor rechaza el SQL, la ventana permanece abierta y conserva nombres, columnas y propiedades para corregir el problema sin rehacer el diseño.
- Al actualizar el diagrama, las relaciones existentes permanecen visibles mientras se releen. La modificación de claves foráneas MySQL/MariaDB se realiza en dos pasos y restaura automáticamente la relación anterior si la nueva definición falla.

## Navegación estable y recarga individual — 0.18.33

- Al modificar una celda y desplazarse con las flechas, el guardado automático actualiza solamente la fila anterior y conserva la fila y columna alcanzadas. La selección ya no regresa al inicio del resultado, incluso con filtros u ordenamiento activos.
- El botón **Recargar** vuelve a ejecutar exclusivamente la sentencia vinculada a la pestaña de resultado actual. Funciona también con consultas agregadas como `SUM(...)` que permanecen en solo lectura, sin ejecutar las otras sentencias del editor; las operaciones que puedan escribir datos no se repiten automáticamente.

## Portapapeles y edición de consultas parciales — 0.18.32

- `Ctrl+C` copia el valor exacto de una celda o la selección tabular, y `Ctrl+V` pega directamente en la celda activa solamente cuando el resultado está en modo de edición y la columna admite cambios. El menú contextual también ofrece **Pegar en la celda**.
- En un `SELECT precio, extendido FROM tabla`, AdisDB obtiene internamente la clave primaria que falte, la mantiene oculta y habilita la edición sin agregar columnas visibles. La clave se usa para actualizar exactamente la fila seleccionada y no se aplica esta ampliación a consultas internas ni a formas ambiguas, vistas o tablas sin clave primaria.

## Conexiones resilientes y consultas más rápidas — 0.18.31

- Una conexión remota que vence por tiempo realiza un segundo intento breve dentro del tiempo total que antes consumía un solo intento. Si tampoco responde, AdisDB indica el servidor y puerto y aclara que todavía no se validaron las credenciales, para distinguir red, VPN, firewall o puerto de un problema de usuario y contraseña.
- MySQL y MariaDB leen los resultados por bloques de 500 filas; MySQL activa el cursor del controlador y reutiliza metadatos de resultados. La información de tabla, columnas y clave primaria necesaria para editar resultados queda en caché por conexión y se invalida automáticamente al cambiar la estructura.
- El menú compacto de cada encabezado ofrece **Orden ascendente**, **Orden descendente** y **Quitar ordenación** con iconos y marca de la dirección activa. La flecha permanece visible junto al icono de filtro y el orden se aplica inmediatamente a las filas cargadas.

## Filtros compactos por columna — 0.18.30

El embudo de cada encabezado abre una ventana compacta al estilo dbForge, con buscador y valores disponibles, además de `NULL`, `No NULL`, limpiar y filtro personalizado. Al volver a abrirla conserva el valor buscado y las condiciones aplicadas; si se pasa al filtro personalizado, el texto escrito aparece ya colocado en la primera condición.

El formulario grande de condiciones personalizadas se centra respecto a la ventana principal de AdisDB, aunque la cuadrícula se encuentre en la parte inferior o en un panel lateral. El menú de clic derecho continúa disponible.

## Administración global de usuarios MySQL/MariaDB — 0.18.29

Cuando el usuario seleccionado ya tiene privilegios globales, el editor abre directamente **Administrador / todo el servidor (`*.*`)**. Así, los permisos dejan de parecer bloqueados por herencia al inspeccionar una base concreta. Desde una base también se puede saltar al ámbito global que concede las casillas heredadas.

La acción **Conceder administración total** aplica el perfil nativo `ALL PRIVILEGES ON *.* WITH GRANT OPTION`. Esto diferencia a una cuenta con acceso total de una cuenta que además puede conceder o retirar permisos a otros usuarios. Los privilegios globales y `GRANT OPTION` también se pueden desmarcar de forma individual para retirar administración sin ocultar los cambios que se enviarán al servidor.

Los encabezados de las cuadrículas muestran un icono de embudo permanente. Al pulsarlo se abre el filtro de esa columna; el embudo cambia de color cuando hay un filtro activo. Se conservan el desplegable existente y todas las acciones mediante clic derecho.

## Permisos, filtros, contenido XML e impresión de reportes — 0.18.28

La administración de usuarios MySQL/MariaDB lee los `GRANT` efectivos y presenta marcados los permisos actuales por base, patrones como `` `%`.* `` y ámbito global `*.*`. Distingue permisos explícitos de heredados, administración de cuentas mediante `CREATE USER` y delegación mediante `GRANT OPTION`; al aceptar genera únicamente los `GRANT` y `REVOKE` necesarios.

Cada columna de resultados incorpora un filtro desplegable con valores distintos, `NULL`, `No NULL` y dos condiciones personalizadas combinables con `AND`/`OR`. Los filtros de distintas columnas se combinan entre sí sin modificar ni volver a ejecutar la consulta.

El editor de textos largos conserva exactamente el contenido y los saltos de línea originales. El XML solo cambia de formato cuando se pulsa **Formatear XML**. En Reportería, la orientación se aplica al instante, la impresión usa exactamente el diseño paginado mostrado, lo adapta proporcionalmente al área imprimible y reutiliza el cálculo existente para responder más rápido sin bloquear la ventana.

## Edición segura de consultas JOIN y guardado por fila — 0.18.6

Los resultados de consultas con `JOIN` ya no quedan forzosamente en solo lectura. El selector de modo muestra cada tabla física que puede modificarse; al elegir una, AdisDB habilita exclusivamente sus columnas y usa su clave primaria completa para identificar la fila. Las tablas sin clave primaria proyectada no se ofrecen, las columnas calculadas siguen protegidas y las escrituras continúan usando parámetros y control de cambios concurrentes.

Al terminar una edición y pasar a otra fila, la fila anterior se guarda automáticamente. Si el servidor rechaza el cambio, el valor permanece marcado como pendiente para corregirlo o descartarlo. **Guardar** continúa disponible para cambios masivos, inserciones y eliminaciones.

## Editores completos de valores y espacio de trabajo compacto — 0.18.5

Al hacer doble clic sobre una columna `TEXT`, `LONGTEXT`, `CLOB`, XML, JSON o un texto largo se abre una ventana amplia con todo el contenido, contador de caracteres, copia completa y carga/guardado UTF-8. Abrir y aceptar sin editar conserva exactamente el valor y sus saltos de línea originales. Los XML muestran **Formatear XML** como acción explícita y segura; nunca se compactan ni reformatean automáticamente. En modo de edición el valor queda como cambio pendiente y solo se envía a la base al pulsar **Guardar**; en solo lectura el diálogo permite inspeccionar y copiar sin modificar datos. Los CLOB ya no se recortan a 10.000 caracteres.

Las columnas `DATE`, `TIME`, `DATETIME` y `TIMESTAMP` abren un selector con calendario, hora hasta segundos, acción **Ahora** y opción para establecer `NULL`. Los tipos JDBC se conservan desde el resultado para que los editores funcionen también al visualizar datos sin habilitar cambios.

La paginación usa flechas compactas en lugar de los textos Anterior/Siguiente. Se retiró la barra inferior global de sentencias y versión para entregar más altura a las cuadrículas; el progreso de operaciones permanece visible en la barra superior y los estados propios continúan dentro de cada pestaña.

## Vicky integrada en el asistente SQL — 0.18.3

El Asistente de IA incorpora **Vicky** como proveedor predeterminado. Se conecta a su agente de bases de datos en el VPS privado mediante Tailscale, conserva el token cifrado con DPAPI y deja el modelo administrado por Vicky. Solo comparte la solicitud y las pestañas visibles de SQL, esquema y plan; no envía credenciales JDBC, filas de resultados ni ejecuta automáticamente el SQL propuesto.

Al abrir el asistente desde una conexión, carga en segundo plano columnas, tipos, claves primarias, índices ordenados y relaciones de las tablas referenciadas en el SQL (hasta 20 tablas y 100.000 caracteres de esquema). **Actualizar contexto de tablas** vuelve a leer esos metadatos sin ejecutar la consulta. Los fallos de permisos o metadatos no disponibles quedan visibles. **Solicitud a enviar** permite inspeccionar el contexto y el JSON sin la clave API; **Diagnóstico** conserva el envío y el resultado HTTP, su duración y los avisos del proveedor. Vicky recibe también el SQL, motor, esquema y plan dentro de la instrucción completa para evitar que se pierdan si el agente solo procesa ese campo. Una respuesta sin SQL se identifica expresamente y no se anuncia como propuesta lista.

## Corrección del autocompletado SQL — 0.18.2

Aceptar una sugerencia con clic, Enter o Tab reemplaza el prefijo escrito sin duplicarlo: `c.ide` se convierte en `c.identificacion`. Se corrige el desfase de posiciones en consultas con saltos de línea de Windows, tanto para columnas como para tablas y JOIN. El cursor queda al final de la inserción, se conserva el SQL posterior y deshacer/rehacer agrupa el reemplazo en un solo paso.

**Esc** cierra el autocompletado y descarta el temporizador y las respuestas pendientes, para que el cuadro no reaparezca al terminar una consulta de metadatos. Sin autocompletado pendiente, Esc conserva su función de cancelar la consulta.

La actualización se ofrece desde el canal HTTPS existente al abrir AdisDB o mediante **Ayuda → Buscar actualizaciones**. Conserva las licencias, conexiones, preferencias y borradores existentes. La autoridad privada del generador de licencias no forma parte de la distribución.

## Corrección del depurador MySQL — 0.18.1

El icono conserva la base de datos original como símbolo principal y añade una A pequeña como distintivo de AdisDB, en escritorio y Android.

Corrige el error `Streaming result set ... is still active` (SQLSTATE S1000) al avanzar o continuar un SP. MySQL Connector/J intentaba restaurar `net_write_timeout` al cerrar un resultado mientras el resultado siguiente del CALL ya estaba abierto. La conexión dedicada de ejecución usa `netTimeoutForStreamingResults=0` para desactivar esa modificación automática del controlador; el perfil guardado y la conexión del editor no se alteran. El streaming sigue activo: no se descartan resultados ni se vuelve a ejecutar el SELECT.

La regresión se reproduce y valida contra una instancia MariaDB aislada utilizando ambos controladores reales incluidos: MySQL Connector/J y MariaDB Connector/J. Se comprueban pausas, pasos, resultados disponibles antes de terminar el SP, varios SELECT, NULL/decimales, bloques con LEAVE, conjuntos vacíos, límite de 10.000 filas, parámetros OUT y cancelación. Ejecuta `tools/test-stored-programs.ps1 -MysqlDriver -WithUi` para el controlador MySQL y el mismo comando sin `-MysqlDriver` para MariaDB.

## AdisDB · Suite AdisOne — 0.18.0

El producto se llama **AdisDB**, integrante de la suite **AdisOne**, con nueva marca en ventanas, menús, icono, reportes e instaladores. Los paquetes se distribuyen como AdisDB para Windows, Linux, macOS y Android. Se conservan el formato de licencias, la autoridad pública, los almacenes de conexiones/contraseñas/preferencias/borradores y los identificadores de actualización existentes. No necesitas volver a activar ni volver a registrar tus conexiones por este cambio de nombre.

El ZIP de Windows incluye lanzadores de compatibilidad para que el actualizador anterior de NexoDB Studio pueda copiar el paquete y reiniciar. El nuevo instalador utiliza AdisDB y mantiene la familia de actualización de Windows; Android conserva applicationId y firma. Los nombres internos `com.nexodb`, las carpetas de datos heredadas y las extensiones de archivos existentes siguen siendo identificadores de compatibilidad. El generador privado de licencias existente continúa funcionando.

## Inspección de variables, scripts SQLyog y errores — 0.17.0

**F10** ejecuta una instrucción completa y pausa antes de la siguiente; un SELECT que ocupa varias líneas se ejecuta como una unidad. Los puntos colocados en una línea de continuación se fijan al inicio de la instrucción. Durante la pausa, pasa el cursor por una variable del código para ver su valor real, tipo, ámbito y línea del contexto; doble clic abre su visualizador. No se ejecuta SQL al pasar el cursor. El historial conserva las últimas 100 pausas con línea, tiempo transcurrido (incluye tiempo detenido) y variables que cambiaron; sus contextos se identifican como históricos.

Las variables JSON con objetos o arrays se muestran como tablas mediante doble clic o **Visualizar variable…**. Las vistas previas truncadas no se interpretan como JSON completo. Los SELECT del SP se reciben por streaming y aparecen en **Resultados en tiempo real** antes de finalizar la llamada; no se repite el SELECT. También sirven para inspeccionar tablas temporales de la misma sesión. MySQL/MariaDB no ofrecen variables de tabla como SQL Server: para este motor se visualizan JSON y los resultados SELECT reales, sin simular tipos de otro motor. Límite de 10.000 filas por conjunto, 100 conjuntos y 4096 caracteres por variable.

En **Procedimientos → Crear ejemplo de depuración…** se abre un borrador revisable. Guarda y aplica, luego abre **Depurar procedimiento…** sobre el nuevo objeto. El ejemplo carga `v_base` mediante SELECT INTO, copia a `v_copia` en la siguiente instrucción, calcula un total, llena una tabla temporal y una variable JSON, devuelve filas y cambia el total. No modifica tablas permanentes; requiere CREATE TEMPORARY TABLES. También está disponible en [examples/sp_debug_variables.sql](examples/sp_debug_variables.sql).

El editor admite y muestra scripts SQLyog con **DELIMITER, USE, DROP … IF EXISTS y CREATE**. Acepta también una definición CREATE sin envoltura. Procesa las directivas en el cliente y valida la definición antes de reemplazar el objeto; el DROP visible no se ejecuta antes de la validación. El script debe corresponder al objeto y base abiertos. Las definiciones nuevas sin nombre coincidente y los scripts con operaciones adicionales se rechazan con detalle. Los separadores finales `$$` se retiran antes de enviar JDBC; se normaliza incluso un bloque pegado como `CREATE ... END$$` sin la directiva inicial, sin alterar literales ni comentarios.

Los errores de consultas y de creación/modificación de SP marcan la línea en rojo y muestran explicación en español, sugerencia, código/SQLSTATE y mensaje original, con **Ir a la línea del error**. Las posiciones se trasladan al documento completo, incluyendo selecciones, varias sentencias y la envoltura DELIMITER. Si el motor no proporciona posición exacta se identifica la instrucción asociada; no se afirma que esa posición sea exacta. El depurador registra el último punto y sus variables también al continuar sin puntos de quiebre para contextualizar un fallo. Editar el texto limpia las marcas anteriores.

Las cuadrículas normales y del depurador incluyen **Exportar…** en Excel (.xlsx), TXT tabulado, CSV, SQL INSERT, TSV, JSON, XML y HTML. El menú permite copiar celda, todas las filas visibles o las filas seleccionadas. Para un SELECT reproducible, la exportación completa incluye todas las páginas, los límites explícitos del SQL y los filtros ejecutados en servidor. El depurador y los resultados que no se pueden volver a ejecutar permiten exportar las filas cargadas; la cuadrícula pide confirmación si solo dispone de parte del resultado.

## Objetos y depuración de procedimientos — 0.16.0

Para **MySQL/MariaDB**, el explorador ofrece Crear (**F4**), Modificar (**F6**) y Eliminar (**Supr**) en Vistas, Procedimientos, Funciones, Triggers y Eventos. Al seleccionar solo el grupo, las acciones que requieren un objeto quedan desactivadas. Las vistas y los eventos ofrecen Renombrar (**F2**); renombrar triggers permanece deshabilitado porque el motor no lo admite directamente. Hay exportación de definición SQL y, para vistas, Ver datos/Exportar datos. Los eventos nuevos se crean deshabilitados.

El editor de objetos envía el cuerpo completo como una sentencia JDBC, sin dividirlo en los puntos y coma internos. **Guardar y aplicar / Ctrl+S** muestra la definición a confirmar. Comprueba cambios concurrentes, protege perfiles de solo lectura y transacciones abiertas, conserva SQL_MODE y restaura el contexto de conexión. Antes de reemplazar rutinas valida la propuesta en una copia; para triggers valida sobre una tabla auxiliar sin datos y conserva el orden respecto a otros triggers si no se cambia su tabla/evento. MySQL requiere DROP/CREATE para cambiar cuerpos de rutinas/triggers: no es atómico y los permisos de rutina pueden necesitar reaplicarse. Ante un error posterior al DROP se intenta restaurar la definición anterior y se informa si la restauración falla.

**Procedimiento → Depurar procedimiento…** abre una sesión real en dos conexiones independientes. Completa parámetros IN/INOUT y variables de sesión, marca puntos junto a las líneas ejecutables o con **F9**, y pulsa **Iniciar depuración**. La primera pausa es automática. **F5** continúa hasta otro punto y **F10** ejecuta la instrucción pausada y se detiene en el siguiente punto instrumentado. El visor resalta la posición y muestra parámetros, variables locales visibles por ámbito, NULL y variables de sesión. **Shift+F5** detiene la conexión de ejecución; cerrar una sesión activa exige detenerla primero.

El backend crea una copia temporal del SP, una rutina de pausa y dos tablas MEMORY con nombres únicos `__nxdbg_…`; elimina esos auxiliares al terminar o cancelar, conservando el procedimiento original. Se ejecuta SQL real: los cambios ya confirmados no se revierten por pulsar Detener. Se requieren permisos CREATE/DROP para las rutinas/tablas auxiliares, acceso al original y permiso para cancelar la conexión propia. Si se pierde el controlador, la rutina aborta la pausa tras unos 20 segundos; un cierre forzoso puede dejar metadatos auxiliares que habrá que retirar cuando ya no exista la sesión.

**Alcance comprobado:** cuerpos BEGIN/END, parámetros IN/OUT/INOUT, variables locales y de sesión, bloques anidados con nombres repetidos, IF/CASE, WHILE/LOOP/REPEAT y cursores con `CONTINUE HANDLER FOR NOT FOUND SET …`. La pausa ocurre antes de cada instrucción instrumentada; los encabezados WHILE/LOOP se interceptan al entrar y los puntos del cuerpo se repiten en cada iteración. DECLARE no es un punto ejecutable. Las llamadas internas se ejecutan completas, sin entrar en sus variables. Para evitar modificar su semántica se rechazan antes de crear auxiliares los handlers generales, SQL dinámico PREPARE/EXECUTE, ROW_COUNT/FOUND_ROWS, diagnósticos y el modo ORACLE de MariaDB. Las variables largas muestran una vista previa señalada de 4096 caracteres; los resultados se muestran hasta 10.000 filas por conjunto. No se implementa depuración nativa de SQL Server/Oracle ni conexión a un SP que ya esté ejecutándose.

Pruebas reales aisladas: `tools/test-stored-programs.ps1 -WithUi` valida los cinco tipos de DDL y menús, pausas reales, bucles, cursores, variables por ámbito, parámetros OUT/NULL, avance de una instrucción, cancelación antes de una escritura y limpieza de auxiliares. Usa MariaDB local exclusivamente en el puerto 43189 y comprueba el directorio de datos antes de modificar la base de prueba. Referencias del motor: [limitaciones de depuración nativa de MySQL](https://dev.mysql.com/doc/refman/8.0/en/stored-program-restrictions.html), [tablas MEMORY](https://dev.mysql.com/doc/refman/8.0/en/memory-storage-engine.html), [cancelación de conexiones](https://dev.mysql.com/doc/refman/8.0/en/kill.html).

## Reportería, IA y análisis de consultas (escritorio 0.15.0)

**Reportería → Diseñador de reportes** y el botón **Reporte…** del resultado abren el módulo independiente `com.nexodb.reporting`. Permite mover y redimensionar objetos en el encabezado, editar títulos, colores y tamaños, agregar indicadores y gráficos de barras, elegir/reordenar columnas, configurar hasta cinco niveles de agrupación y calcular conteo, suma, promedio, mínimo y máximo. Ofrece deshacer/rehacer, vista previa paginada, orientación vertical/horizontal, encabezados de detalle repetidos, continuación de grupos y pie con origen/número de página. Los gráficos muestran hasta ocho categorías principales, sin inventar un total para promedios o mínimos.

La orientación cambia inmediatamente al marcar **Horizontal**, sin depender de **Aplicar página**. La impresión reutiliza el mismo diseño ya paginado de la vista previa, lo centra dentro del área imprimible y conserva su proporción; no vuelve a calcular el reporte por cada página solicitada por Windows. El envío a la impresora se ejecuta en segundo plano y muestra su estado, por lo que la ventana no queda bloqueada. La exportación PDF también reutiliza la paginación visible cuando está actualizada.

Las plantillas **.nxreport** guardan el diseño y sus campos, sin SQL, contraseñas ni filas. Se reutilizan con resultados que tengan las mismas columnas en el mismo orden. **HTML y PDF** conservan el diseño visual; **CSV y Excel (.xlsx)** exportan los datos con encabezados de grupo, subtotales y total general en columnas. El PDF se renderiza a 144 dpi para conservar fuentes y Unicode; su texto es una imagen, no texto seleccionable. El módulo usa una copia de las filas cargadas de un resultado, incluida su página/límite actual, y sigue funcionando después de desconectar. Para un reporte completo, carga primero todas las filas necesarias desde el editor.

La compilación produce además `build/nexodb-reporting.jar`, reutilizable fuera de AdisDB con Java 17 y las bibliotecas estándar `java.base` y `java.desktop`. Su contrato es `ReportData` → `ReportDesign` → `ReportPlan`; `ReportDesignerPanel` recibe un proveedor de resultados y un adaptador CSV/XLSX. No depende de JDBC, licencias, preferencias ni clases de interfaz de AdisDB. `ReportStore` guarda plantillas y `ReportExporter` crea archivos mediante reemplazo atómico.

El pie de cada tabla muestra el **tiempo de consulta en milisegundos**, además del tiempo que se conserva en Mensajes, el rango cargado y los botones **Anterior / Siguiente**. El selector ofrece **100, 500, 1000 y Personalizado (1–10000)**. Para avanzar se vuelve a ejecutar un único SELECT/WITH de lectura y se recupera la ventana solicitada mediante JDBC, conservando LIMIT/TOP escritos en el SQL. Esta alternativa portátil recorre las filas anteriores: páginas lejanas pueden costar más que paginación nativa. Usa ORDER BY para un orden estable; cambios concurrentes pueden mover registros. El orden y filtro de la cuadrícula se aplican a la página cargada. CALL, EXEC y lotes con escrituras no se repiten para paginar. Si cambia la base/esquema, primero hay que volver al origen del resultado.

**Inteligencia artificial → Asistente de IA** genera SQL y propone optimizaciones de consultas o procedimientos. Permite utilizar **Vicky** en el VPS privado mediante Tailscale, **OpenAI Responses**, un endpoint compatible con Chat Completions u **Ollama local**. Al elegir Vicky se configura automáticamente su agente especializado de bases de datos; solo debes guardar el token privado. La solicitud, el SQL, el esquema y el plan son editables y visibles antes de enviar; no se incorporan filas, credenciales ni resultados automáticamente. La propuesta abre una consulta nueva en Solo lectura y nunca se ejecuta automáticamente. La clave puede permanecer en la sesión o guardarse en el almacén seguro nativo; la configuración ordinaria no guarda la clave. Para OpenAI se utiliza `store:false`; el transporte no sigue redirecciones. Referencias de los contratos: [Responses API](https://developers.openai.com/api/reference/resources/responses/methods/create), [compatibilidad de Ollama](https://docs.ollama.com/api/openai-compatibility).

**Consulta → Plan de ejecución (Ctrl+L)** muestra operadores conectados, propiedades, una tabla ordenable de costos/tiempos, el documento original y las recomendaciones de índices que entregue el motor. **Analizar con IA** prepara el SQL y el plan en el asistente, sin enviarlos todavía. Los costos estimados se distinguen de los milisegundos observados; los tiempos de operadores pueden incluir hijos o promedios por loop y no deben sumarse.

| Motor | Plan estimado | Plan real |
| --- | --- | --- |
| SQL Server | SHOWPLAN_XML, SELECT/WITH o EXEC | STATISTICS XML para SELECT/WITH, con confirmación |
| MySQL | EXPLAIN FORMAT=JSON | EXPLAIN ANALYZE FORMAT=TREE, según versión |
| MariaDB | EXPLAIN FORMAT=JSON | ANALYZE FORMAT=JSON, según versión |
| PostgreSQL | EXPLAIN FORMAT JSON | EXPLAIN ANALYZE, BUFFERS y JSON |
| SQLite | EXPLAIN QUERY PLAN, detalle básico | No disponible por esta interfaz |
| H2 | EXPLAIN, detalle textual | EXPLAIN ANALYZE, con las métricas que reporte H2 |

El gráfico muestra los tiempos disponibles, índice utilizado, forma de acceso y filas reales/leídas; la tabla permite ordenar las métricas y consultar sus propiedades. Los tiempos de MySQL/PostgreSQL se identifican como promedios por loop; SQL Server muestra el máximo de tiempo entre hilos y suma filas/CPU, sin sumar tiempos de operadores. Cuando el motor proporciona el tiempo total de la consulta, se muestra separado de la duración de obtención del plan. Las métricas ausentes permanecen sin reportar; los costos estimados no se convierten en milisegundos.

La pestaña **Diagnóstico de rendimiento** señala escaneos y ordenamientos de al menos 100.000 filas, lecturas de al menos 10.000 filas que superan 100 veces las filas devueltas y derrames a disco reportados. Son umbrales orientativos: distingue volúmenes reales de estimados, y un escaneo no demuestra por sí solo que falte un índice. Explica cuándo revisar filtros, JOIN, selectividad, orden de columnas y ORDER BY; las recomendaciones SQL del optimizador se mantienen separadas de estas observaciones.

El plan real ejecuta el SELECT y requiere confirmación. SQL Server necesita permisos SHOWPLAN y permisos para las instrucciones analizadas; el módulo restaura SHOWPLAN/STATISTICS al terminar, incluso ante error. Las recomendaciones de índices se abren como SQL para revisar, sin aplicarse. El plan Oracle y la depuración nativa de SQL Server/Oracle siguen fuera de esta integración; MySQL/MariaDB incorporan la copia instrumentada descrita en 0.16.0. Referencias: [XML de planes de SQL Server](https://learn.microsoft.com/en-us/sql/relational-databases/performance/save-an-execution-plan-in-xml-format), [MySQL EXPLAIN](https://dev.mysql.com/doc/refman/8.0/en/explain.html), [MariaDB ANALYZE JSON](https://mariadb.com/docs/server/reference/sql-statements/administrative-sql-statements/analyze-and-explain-statements/analyze-format-json), [PostgreSQL EXPLAIN](https://www.postgresql.org/docs/current/sql-explain.html).

Validación: H2 real para ejecución/paginación/EXPLAIN, servidor HTTP local para IA, fixtures XML/JSON para SQL Server/MySQL/PostgreSQL, exportaciones y pruebas del diseñador. La validación no sustituye probar permisos, versiones de servidor y modelos con la conexión/API real del usuario. Los paquetes de escritorio y su manifiesto corresponden a 0.18.0; Android mantiene su versión y manifiesto independientes.

Otros cambios de escritorio 0.15.0: **Tab** acepta el autocompletado y deja el cursor al final de la inserción, incluido el alias de tabla. **F5 / Ctrl+Enter** ejecutan únicamente el texto seleccionado; sin selección ejecutan todas las sentencias del editor, incluida la última aunque no termine en `;`. Cada resultado abre una pestaña independiente; también se recogen todos los resultados JDBC de `CALL` / `EXEC`, intercalados con sus conteos de filas afectadas. Si hay un error posterior se conservan los resultados anteriores. Los lotes con escrituras se detienen en el primer error y mantienen las confirmaciones y restricciones existentes.

**Exportar… / Ctrl+Shift+E** incluye **Excel (.xlsx)** para el resultado activo, además de CSV y los demás formatos. El libro conserva encabezados, números, booleanos, texto Unicode e identificadores de más de 15 dígitos, y mantiene el texto como texto. Incluye filtro y encabezado fijo por hoja. Si el resultado supera el límite de filas de Excel, añade hojas consecutivas. Las celdas que superan 32.767 caracteres requieren un formato como CSV para conservar el texto completo.

**Android 0.14.6** corrige el error `Cannot read properties of null (reading forEach)` al mostrar consultas SELECT. Incluye una prueba de interfaz en el WebView real para consultas con filas, resultados vacíos y varias pestañas. [Descarga e instalación](android/README.md). Android mantiene su versión en `android/VERSION` y su propio manifiesto de actualización.

La versión **0.14.6** incorporó [consulta y selección de registros relacionados por claves foráneas](docs/foreign-key-lookup.md), con búsqueda, paginación y asignación al borrador. Android incorpora la misma búsqueda y una pantalla de actualización con reintento de instalación. Añade formularios de conexión adaptados al motor, apertura de SQLite mediante selector de archivo y administración de usuarios para MySQL/MariaDB, PostgreSQL, SQL Server, Oracle y H2, con generación de contraseñas. Consulta la [guía de conexiones y usuarios](docs/users-and-connections.md). Mantiene las conexiones inactivas con comprobaciones periódicas y recuperación de sesiones sin transacciones, conservando base/esquema y modo de lectura. No repite consultas ni recupera silenciosamente una transacción interrumpida. Al aceptar tablas en FROM/JOIN, el editor propone alias breves como `ct_ventas AS v` y `ct_clientes AS c`, con sufijos para evitar repeticiones. Los JOIN por claves foráneas y el constructor visual utilizan estos identificadores, respetando los alias existentes. Añade la primera aplicación **Android** con conexión directa a bases de datos y mejora el escritorio con iconos de herramientas, sugerencias JOIN basadas en claves foráneas y diagramas con cuadrícula, colores, cierre de tarjetas y tamaño ajustable. Los instaladores y manifiestos se generan con la misma versión. Consulta las [descargas e instalación de Android](android/README.md) y la [distribución de escritorio](docs/multiplatform.md).

La versión **0.13.1** incorpora relaciones visuales: arrastra una columna hija sobre la columna referenciada, o usa clic derecho sobre una columna o una línea del diagrama. Puedes crear, modificar y eliminar claves foráneas, con columnas compuestas y acciones ON DELETE/ON UPDATE. El diálogo permite revisar el SQL, abrirlo en una consulta nueva o aplicarlo con confirmación Sí/No. Esc cancela el enlace. Actualizar conserva las tablas y sus posiciones en el diagrama.

Al hacer doble clic en una tabla MySQL/MariaDB se abre **Estructura**, con la pestaña **Datos** al lado. La ficha ofrece **Columnas, Índices, Claves foráneas, Avanzado y Vista previa SQL**, encabezado con motor/charset/collation, cuadrícula de columnas con casillas, tipos, longitud, predeterminados SQL, PK, NOT NULL, UNSIGNED, auto incremento, comentarios y expresiones generadas. **Editar estructura** se activa explícitamente. Los índices tienen un selector con casillas, orden de columnas y longitud de prefijo; las relaciones permiten elegir la base, tabla y parejas de columnas, incluso otra base del mismo servidor. Avanzado incluye comentario, auto incremento, formato de fila y opciones de almacenamiento.

Los cambios de esta ficha quedan en un borrador hasta **Guardar cambios** y confirmar el SQL. Revertir, cerrar con cambios pendientes y eliminar elementos del diseño explican su efecto. Se genera un único ALTER TABLE; se conserva el modo de solo lectura de la conexión, se bloquean transacciones abiertas y se comprueba que la estructura o el modo de escape SQL no hayan cambiado. Columnas e índices con atributos especiales no cubiertos por el editor requieren SQL manual para conservar esos atributos; los demás motores mantienen su visor anterior.

Se corrige `setMaxRows() out of range. 2147483647 > 5000000`: desmarcar **Limitar filas** utiliza el valor JDBC **0 (sin límite)**, manteniendo cualquier LIMIT escrito en el SQL. El doble clic de búsqueda abre la fila pulsada después de ordenar los resultados y espera a que termine la búsqueda. Validado con pruebas de arrastre y menús Swing, 1.205 filas sin límite, confirmaciones No/Sí y una instancia MariaDB aislada para índices, relaciones entre bases, columnas generadas, predeterminados y protección de cambios concurrentes.

La versión **0.13.0** permite abrir consultas desde archivos **.sql** (Ctrl+O), guardarlas (Ctrl+S) y guardarlas con otro nombre (Ctrl+Shift+S), en UTF-8. Reconoce UTF-8 con BOM y UTF-16 con BOM al abrir. Las pestañas muestran el nombre del archivo y un asterisco si hay cambios; conservan su asociación al archivo en el borrador de sesión. Si el archivo cambió externamente, pide utilizar Guardar como para evitar sobrescribir esa versión. **Ctrl+Z / Ctrl+Y** deshacen y rehacen por pestaña, sin contar los cambios de resaltado como ediciones; el autocompletado se deshace en un solo paso. La exportación de resultados pasa a **Ctrl+Shift+E**.

El botón **+** es compacto y abre un menú con consulta nueva, abrir SQL, constructor visual, diseñador de esquemas, búsqueda de datos e historial. **Ctrl+T** crea otra consulta. Las herramientas visuales para MySQL/MariaDB generan SELECT con columnas, alias, agregados, filtros, orden, DISTINCT, límites y JOIN; el diseñador muestra tablas y relaciones, permite arrastrarlas, guardar el diagrama y generar SQL de tablas o claves foráneas para revisarlo en otra consulta. El historial local conserva hasta 500 sentencias ejecutadas con su conexión, base, tiempo y resultado, sin volver a ejecutarlas automáticamente.

**Herramientas avanzadas** reúne comparación y sincronización revisable de datos/esquemas, importación externa CSV/TSV o copia desde otra conexión, perfil y enmascaramiento seguro, generación de datos de prueba, reportes y respaldos programados, administración de tareas y reconstrucción de autocompletado. La búsqueda acepta palabras, frases, OR y exclusiones con `-`; muestra hasta 100 coincidencias por tabla y puede abrir el SELECT correspondiente en el editor. El importador CSV/TSV para MySQL/MariaDB permite revisar y mapear columnas, conserva la diferencia entre NULL y cadena vacía, verifica que el archivo no haya cambiado y revierte el lote ante error o cancelación.

Las tareas programadas usan conexiones independientes, conservan su configuración por usuario y se pausan si cambian el SQL aprobado, la conexión o la licencia. Los reportes SELECT producen HTML y CSV; los respaldos MySQL/MariaDB producen SQL completo. Las contraseñas se conservan en memoria durante la sesión o se obtienen del almacén cifrado existente de Windows. No se guardan contraseñas en los archivos de tareas ni en el comando del sistema. La creación de tareas que escriben SQL exige autorización explícita y revisión del archivo. La ejecución automática usa esa autorización; no muestra una pregunta en cada horario.

En Windows, **Activar ejecutor externo** registra `AdisDB Tasks.exe` en el Programador de tareas para comprobar cada minuto si llegó la hora de un trabajo, con la misma cuenta del usuario, incluso si la ventana principal está cerrada. El ejecutor aplica la misma licencia/prueba y el mismo almacén DPAPI. Un bloqueo compartido evita ejecuciones duplicadas entre el agente y la aplicación. Cada respaldo programado crea un manifiesto con SHA-256, tamaño, base, motor, filas y versión; puede verificarse desde la interfaz. La retención elimina únicamente versiones antiguas pertenecientes a esa misma tarea y conserva el número configurado. ODBC/Access, Excel y envío SMTP continúan fuera de esta fase.

Se consultaron las referencias oficiales de SQLyog para [archivos SQL](https://webyog.com/article/37-file-management/), [atajos](https://sqlyogkb.webyog.com/article/41-keyboard-shortcuts), [constructor visual](https://webyog.com/article/58-the-sqlyog-query-builder/), [diseñador](https://sqlyogkb.webyog.com/article/166-the-sqlyog-schema-designer) y [agente de tareas](https://faq.webyog.com/content/27/114/en/introduction-to-the-_sqlyog-job-agent_-sja.html). Las herramientas de esta entrega tienen el alcance descrito arriba; no representan una reproducción completa de SQLyog Ultimate.

## Seguridad de acciones y límite de filas

Cada consulta nueva comienza en **Solo lectura**. Las instrucciones de escritura requieren desactivar ese modo de forma explícita y confirmar **Sí/No** con el servidor, la base y el SQL que se ejecutará; un error detiene el lote de escritura. Las conexiones protegidas como solo lectura en su perfil conservan esa restricción. La cuadrícula también inicia en **Solo lectura**: un doble clic no la desbloquea. Elige **Editar datos** y confirma para habilitar cambios; Guardar pide confirmación antes de escribir. Insertar, duplicar, asignar NULL, marcar eliminaciones y descartar cambios explican su efecto. La edición de estructura, administración de usuarios, copias, importación, restauración y exportación solicitan confirmación antes de aplicar su acción. Las lecturas SELECT, búsquedas y actualizaciones del visor no preguntan.

**Limitar filas** está activado inicialmente en **1.000**, tanto en el editor como en los datos de tabla. Desmarcarlo permite leer todas las filas devueltas por la sentencia, conservando cualquier LIMIT/TOP escrito expresamente en el SQL. La cuadrícula mantiene los resultados cargados en memoria; una lectura sin límite de tablas grandes puede necesitar más memoria.

## Licencias y generador privado

Cada instalación dispone de **15 días de prueba sin licencia**, contados desde el primer arranque. La fecha se conserva al actualizar la aplicación y se controla el retroceso del reloj. Al vencer, AdisDB solicita una licencia antes de abrir el espacio de trabajo. El usuario puede cargar un archivo **.nexolicense** o pegar la clave completa desde **Ayuda → Licencia de AdisDB…**. La validación utiliza **Ed25519** y una clave pública incorporada. El archivo firmado incluye titular, fecha de emisión, inicio y vencimiento opcional; las licencias son **transferibles entre equipos**, y una licencia ilimitada no vence. Su identificador tiene **49 caracteres**; para activar se necesita el archivo o la clave firmada completa, no solo ese identificador.

El generador administrativo se encuentra en `license-issuer/private-dist/NexoDB License Manager/` e incluye Java para Windows. Su ZIP privado es `license-issuer/private-dist/NexoDB-License-Manager-1.0.1-win64.zip`: **extrae todo el ZIP** y abre `NexoDB License Manager.exe` dentro de la carpeta extraída. Es una aplicación portátil; conserva juntas las carpetas `app` y `runtime` y el ejecutable. La ubicación de la autoridad se lee desde `app/issuer.properties`, compatible con rutas que contienen espacios y acentos. Si trasladas la autoridad, selecciónala con el botón **…**. La autoridad cifrada, la contraseña inicial y una licencia ilimitada para tu instalación están únicamente en **`.signing`**, con instrucciones en `.signing/LEEME.txt`. Desbloquea `issuer.nxvault` con la contraseña inicial de esa carpeta y cambia la contraseña de la autoridad. Puedes elegir días, meses, años o duración ilimitada y guardar el archivo para el cliente. Conserva una copia de seguridad privada de la autoridad; no la reemplaces al compilar otra versión.

**No publiques `.signing` ni la aplicación administrativa privada.** Git excluye esas carpetas y los archivos de licencia. El cliente y sus paquetes no contienen la clave privada, la contraseña inicial ni la licencia del administrador. Para reconstruir el generador: `./license-issuer/build.ps1 -Package`; para una autoridad totalmente nueva en una distribución nueva: `-InitializeAuthority` (no reemplaza una autoridad existente).

Para verificar el ejecutable con su Java incluido: `./tools/verify-issuer-launcher.ps1`. La comprobación abre y cierra la ventana bloqueada, comprueba la ubicación de la autoridad y los proveedores criptográficos, sin desbloquear ni modificar la autoridad. `python tools/verify-license-packages.py` revisa también los argumentos del lanzador y la separación entre archivos públicos y privados.

Las licencias se validan sin servidor de activación: no hay revocación remota ni control de instalaciones simultáneas. El vencimiento depende del reloj local, con detección local de retrocesos para licencias con vencimiento. Los paquetes públicos de GitHub siguen siendo descargables; la licencia controla el uso y el actualizador de la aplicación. Versiones anteriores a 0.13 no pueden restringir retroactivamente su descarga; al abrir 0.13 se solicita la activación. La firma de licencias no sustituye la firma Authenticode/Developer ID de los ejecutables, que sigue pendiente de los certificados del distribuidor.

La firma impide crear licencias compatibles sin la autoridad privada. No impide que una persona modifique o recompile el código público del cliente para eliminar sus comprobaciones. Para imponer revocación, concurrencia o controles independientes de un cliente modificado se necesita un servicio de licencias en el servidor.

La versión **0.12.0** abre los scripts generados por comparaciones y las plantillas SQL en **pestañas de consulta independientes**. El SQL anterior se conserva y no forma parte del nuevo script. **Consulta → Nueva consulta**, **Ctrl+N** o **+** crean otra pestaña; cada pestaña tiene su botón de cierre. El borrador local conserva todas las pestañas y sus cursores al reiniciar, sin ejecutar su contenido. Las consultas nuevas empiezan vacías; al recuperar un borrador antiguo se elimina únicamente la cabecera de ayuda predeterminada conocida, conservando el resto del SQL y los comentarios del usuario.

El resaltado, las mayúsculas automáticas y el autocompletado comparten un vocabulario ampliado de palabras SQL, tipos y funciones, incluyendo **YEAR** y **DECLARE**. Se complementa con las palabras y funciones publicadas por el controlador JDBC y, cuando está disponible, con `INFORMATION_SCHEMA.KEYWORDS` de MySQL/MariaDB. Las cadenas, los comentarios y los identificadores entre comillas no se convierten en palabras clave.

**Base de datos → Respaldo SQL…** e **Importar / restaurar SQL…** permiten respaldar y restaurar tablas o bases MySQL/MariaDB. También están en el menú contextual de la conexión, la base y la tabla. El respaldo ofrece casillas por objeto y categoría, estructura y datos / solo estructura / solo datos, y opciones avanzadas para CREATE DATABASE/USE, DROP, DEFINER, claves foráneas y una lectura consistente de InnoDB. Incluye todas las filas, sin aplicar el límite del visor. El archivo de destino se reemplaza únicamente al completar el respaldo.

Para restaurar, selecciona un archivo **SQL UTF-8**, la base de destino y **Revisar archivo**. Se muestra una vista previa y el número de sentencias que modifican o eliminan datos u objetos; **Importar SQL** solicita revisar el servidor y el destino antes de ejecutar. Por defecto redirige las referencias de la base de origen hacia el destino seleccionado y omite CREATE DATABASE/USE del archivo. La opción avanzada de respetar nombres permite archivos de varias bases. Un archivo que cambió después de revisarse debe revisarse otra vez. La importación usa una conexión independiente, admite DELIMITER y dumps nativos MySQL/MariaDB, se detiene al primer error y muestra su línea.

Las operaciones no cambian la transacción del editor. La importación requiere una conexión habilitada para escritura. Los cambios DDL de MySQL/MariaDB pueden confirmarse inmediatamente y permanecer tras un error o cancelación; el asistente lo indica antes de restaurar. Selecciona las dependencias necesarias de vistas y rutinas; los permisos determinan qué objetos se pueden respaldar. Una lectura consistente cubre InnoDB, requiere evitar cambios DDL durante el respaldo y no garantiza consistencia en otros motores. Los respaldos contienen los datos y objetos seleccionados, sin usuarios, privilegios del servidor ni configuración del servidor. Una sentencia individual admite hasta 32 MB; el respaldo genera INSERT por lotes y avisa si una fila supera el límite. Los paquetes macOS siguen pendientes de firma Developer ID y notarización; no se han eliminado esas advertencias.

La versión **0.11.4** activa la edición de resultados con doble clic o F2. Las casillas resaltan toda la fila, conservando su identidad al ordenar o filtrar. El clic derecho, la flecha de la celda o el botón ▾ abren un menú con inserción, duplicación, eliminación de filas marcadas, guardado/cancelación, NULL, cadena vacía, valor predeterminado, filtros, copia y exportación. Las operaciones permanecen pendientes hasta Guardar; el lote se aplica en una transacción y las eliminaciones se confirman antes de ejecutarse.

El editor guarda automáticamente todo el texto SQL, incluidas las sentencias no ejecutadas, y recupera su contenido y posición del cursor en el siguiente inicio. Guarda un borrador local por usuario junto a las preferencias; utiliza UTF-8 y reemplazo atómico. También guarda antes de cerrar o instalar una actualización. Recuperar el texto no abre conexiones ni ejecuta consultas.

Para publicar con identidad verificable, consulta la [guía de firma Windows y notarización macOS](docs/signing.md). Los paquetes generados sin certificados permanecen sin firma y pueden mostrar advertencias del sistema. La firma no garantiza eliminar inmediatamente las alertas de reputación de SmartScreen.

La versión **0.11.3** convierte los resultados de consultas en una cuadrícula con barra de acciones: **Editar, Guardar, Descartar, NULL y Recargar**. Las celdas modificadas se resaltan y se guardan juntas al pulsar Guardar; respeta el modo Auto-commit y las transacciones manuales. La edición requiere un SELECT de una tabla física con todas las columnas de su clave primaria. Un cambio concurrente provoca la reversión del lote, conservando los cambios pendientes para corregirlos o descartarlos.

Las casillas iniciales permiten marcar filas; las cabeceras seleccionan columnas completas y muestran una flecha de filtro en cada campo. La flecha ofrece los valores distintos cargados, `NULL`, `No NULL`, limpieza y un filtro personalizado con dos condiciones combinables mediante `AND`/`OR`: igualdad, diferencia, contiene, empieza/termina con, comparaciones, vacío y `NULL`, con opción de distinguir mayúsculas. Los filtros de distintas columnas se combinan con `AND` y actúan sobre la página ya cargada, sin reescribir ni ejecutar otra vez el SQL original. El menú contextual también ofrece copia, ordenación y acceso al editor para agregar/eliminar campos de la tabla. Estos cambios de estructura se revisan en su formulario y la eliminación solicita confirmación. Las filas marcadas conservan su identidad al ordenar o filtrar.

El autocompletado SQL incluye las columnas de las tablas utilizadas en SELECT, WHERE, UPDATE/SET e INSERT. Reconoce `tabla.` y `alias.`, carga los metadatos en segundo plano y conserva una caché breve por conexión y base. **Actualizar objetos** y los cambios de estructura invalidan la caché. Mantiene Ctrl+Espacio y la aceptación con clic, Enter o Tab.

Para reproducir las pruebas de escritura y de la cuadrícula en Windows, ejecuta `./tools/test-query-edit.ps1`: descarga un controlador H2 oficial verificado y ejecuta las pruebas exclusivamente sobre bases temporales en memoria, sin utilizar perfiles de conexión guardados.

Para las pruebas reales de respaldo/restauración, `./tools/test-sql-transfer.ps1` requiere MariaDB instalado (por defecto `C:\Program Files\MariaDB 12.3\bin`, configurable mediante `-MariaDbBin`). Crea una instancia temporal propia bajo `build`, escucha únicamente en `127.0.0.1:43179`, rechaza un puerto ocupado y no carga configuraciones ni perfiles personales. Las pruebas verifican el directorio del servidor antes de escribir y cierran su proceso al terminar; no instalan servicios. Comprueban más de 1.200 filas, Unicode, binarios, precisión decimal, fechas cero, IDs cero, columnas generadas, geometría, vistas dependientes, procedimientos, funciones, triggers, eventos y compatibilidad con un dump nativo independiente. También verifican cancelación, archivos modificados tras la revisión y detención/reversión al primer error.

La versión **0.11.2** añade selección por casillas de tablas y vistas antes de comparar esquemas, con búsqueda y acciones Todas/Ninguna. La comparación solo lee y compara los objetos marcados. Conserva las bases por conexión y las tablas seleccionadas durante la sesión, incluso al cerrar y volver a abrir la comparación. La lectura de columnas se agrupa para evitar una consulta por tabla y las conexiones independientes se leen en paralelo. La prueba de conexión muestra un resultado destacado, con servidor, base utilizada y tiempo de respuesta.

Esta entrega incluye instalador **EXE para Windows x64**, **DEB para Linux x64 y ARM64**, y **aplicación macOS con instalador `.command` para Intel y Apple Silicon**. Los cinco paquetes incluyen Java 17 para su sistema y arquitectura. Consulta los nombres e instrucciones en la [guía de distribución](docs/multiplatform.md). Los paquetes de macOS no están firmados ni notarizados.

La versión 0.11.1 aplica el idioma inmediatamente al guardar las preferencias. Actualiza los menús, botones, pestañas y ayudas de las ventanas abiertas sin cerrar conexiones ni modificar consultas, datos o nombres de objetos. También permite volver a español o usar el idioma del sistema durante la misma sesión.

La versión 0.11.0 añade **Preferencias → Idioma y apariencia** con Español, English, idioma del sistema y temas claro, oscuro o según el sistema. El editor SQL adapta su fondo y resaltado al tema sin modificar las consultas. Las preferencias se guardan por usuario.

El actualizador comparte la descarga HTTPS segura con los controladores: reintenta TLS 1.2 y la conexión nativa cuando falla el handshake, mantiene la validación de certificados y la comprobación SHA-256, y distingue errores de red, TLS y canal no publicado (HTTP 404). Los manifiestos admiten paquetes por sistema y arquitectura.

Hay un paquete Java universal instalable por usuario en **Windows, Linux y macOS** (requiere Java 17+), además de scripts para generar instaladores nativos con runtime en cada sistema. Consulta la [guía de distribución multiplataforma](docs/multiplatform.md) para instalación, requisitos, temas, idiomas y publicación de actualizaciones.

La versión 0.10.6 corrige las conexiones PostgreSQL sin base indicada: ya no utiliza el nombre del usuario como base. **Probar** y **Guardar y conectar** muestran un selector con las bases disponibles para ese usuario, filtradas por permiso `CONNECT` y sin plantillas. Al elegir una base se abre una conexión real a ella; el editor, el buscador y el autocompletado trabajan sobre esa base.

La versión 0.6.0 incorpora un explorador de objetos con menús contextuales, pestañas para datos, columnas, índices y DDL, navegación de vistas, procedimientos, funciones, triggers y eventos, además de comparación de esquemas con generación de scripts revisables.

La versión 0.6.1 añade selección persistente de la base activa, reconocimiento de `USE`, edición de celdas con guardado inmediato mediante clave primaria, administración de usuarios MySQL/MariaDB e indicadores de progreso durante las operaciones.

La versión 0.6.2 incorpora autocompletado SQL automático y manual con `Ctrl+Espacio`, sugerencias de palabras clave, bases, tablas y vistas, además de un buscador global de objetos sobre el explorador.

La versión 0.7.0 incorpora comparación de datos entre dos bases visibles en la conexión activa. Utiliza claves primarias para detectar filas faltantes, adicionales o modificadas, ofrece normalización de textos y genera scripts revisables de inserción y actualización.

La versión 0.7.1 corrige el foco del autocompletado SQL. Las sugerencias se aceptan con un clic, `Enter` o `Tab` sin sacar el cursor del editor.

La versión 0.7.2 conserva las fechas cero de MySQL como texto durante consultas y comparaciones, evitando el error `Zero date value prohibited`.

La versión 0.7.3 limita la búsqueda a la base activa e incluye tablas, vistas, procedimientos, funciones, triggers y eventos. La comparación de datos muestra, abre y guarda el script de sincronización.

La versión 0.7.4 permite seleccionar individualmente las tablas que se compararán, añade la acción global `F5`, inicia el selector con “Seleccione una base…” y elimina comentarios redundantes del script de sincronización.

AdisDB mantiene varias conexiones abiertas y separadas en el explorador de objetos. También puede recordar la contraseña con el almacén seguro del usuario actual (DPAPI, Llavero o Secret Service), sin guardarla en el perfil ni mostrarla después.

La versión 0.10.0 exporta resultados y tablas a CSV, TSV, JSON, XML, HTML y SQL, permite copiar tablas entre bases o conexiones abiertas y añade resaltado de sintaxis con conversión automática de palabras reservadas a mayúsculas. Expandir una base con doble clic ya no la selecciona en el editor SQL. El editor de tablas permite crear, modificar y eliminar columnas; crear índices normales o únicos; y administrar claves foráneas con reglas de actualización y eliminación.

Las comparaciones de estructura y datos permiten elegir por separado la instancia y la base de origen y destino. En la comparación de datos se pueden incluir todas las tablas o escogerlas individualmente. Los índices y relaciones existentes se pueden modificar desde sus propias pestañas. El buscador de objetos incluye una X y admite Esc para limpiar el filtro y volver al árbol completo.

La versión 0.10.4 añade MongoDB mediante su **Atlas SQL Interface** y el controlador JDBC oficial completo. También incorpora un selector SSL/TLS visible con modos automático, requerido, verificación completa y sin cifrado, además de un reintento guiado cuando PostgreSQL rechaza el handshake.

La versión 0.10.5 corrige la descarga bajo demanda de controladores JDBC. Usa el servidor canónico de Maven Central, reintenta con TLS 1.2 y, si Java es bloqueado por el proxy o antivirus, utiliza la conexión HTTPS nativa de Windows. PostgreSQL no se incluye previamente: se descarga al pulsar **Verificar / descargar driver** o al iniciar la primera conexión, y se valida con SHA-256 antes de usarlo.

Canal estable de actualizaciones: `https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/update-manifest.json`. El workflow de publicación admite `STABLE`, `BETA` y `NIGHTLY`: el canal estable conserva esta URL y los canales de prueba se escriben en `dist/channels/beta` y `dist/channels/nightly`, con un campo `channel` obligatorio en cada manifiesto. La publicación 0.19.132 usa el canal estable. El flujo manual con verificación previa se documenta en la lista de entrega. Los demás archivos generados permanecen excluidos de Git.

La versión 0.10.3 añadió en el formulario de conexión el botón **Verificar / descargar driver**. Comprueba el archivo, su firma y la clase JDBC sin abrir una conexión; si falta, lo descarga y muestra el progreso. También diferencia los errores de controlador de los rechazos SSL/TLS del servidor.

La versión 0.10.2 descarga automáticamente los adaptadores JDBC que falten para PostgreSQL, SQL Server, Oracle, SQLite y H2. Los guarda en el perfil local de Windows, comprueba una firma SHA-256 fijada por AdisDB y muestra el progreso antes de volver a intentar la conexión. MySQL y MariaDB continúan incluidos en la aplicación.

La versión 0.10.1 corrigió las copias interrumpidas por fechas cero: transfiere estos valores como texto compatible, ejecuta los nuevos lotes dentro de una transacción, permite reanudar copiando únicamente claves primarias faltantes y verifica conteos, faltantes y filas adicionales.

Cliente de bases de datos de escritorio, portable y extensible mediante JDBC.

## Funciones incluidas

- Perfiles de conexión para PostgreSQL, MySQL, MariaDB, SQL Server, Oracle, SQLite y JDBC genérico.
- MySQL Connector/J oficial incluido y detectado automáticamente.
- MariaDB Connector/J incluido, con cambio automático cuando el servidor solicita `auth_gssapi_client`.
- Selector explícito entre usuario/contraseña y autenticación integrada de Windows (GSSAPI/SSPI) para MySQL/MariaDB.
- Descarga automática bajo demanda de los controladores JDBC registrados, con verificación SHA-256; también admite archivos `.jar` seleccionados manualmente.
- Explorador de catálogos, esquemas, tablas, vistas y columnas.
- Editor SQL con ejecución de la selección o de todas las sentencias cuando no hay selección.
- Cancelación de consultas, límite de filas, transacciones manuales, `commit` y `rollback`.
- Resultados ordenables en pestañas y exportación Excel (.xlsx), CSV, TSV, JSON, XML, HTML y SQL.
- Historial local de consultas.
- Actualizaciones seguras desde la propia aplicación con verificación SHA-256.
- Icono propio para la ventana y el ejecutable de Windows.
- Interfaz moderna FlatLaf con iconos vectoriales y los logotipos reales de cada motor.
- Las contraseñas nunca se guardan.

## Ejecutar durante el desarrollo

Requiere JDK 17 o superior.

```powershell
.\run.ps1
```

El script compila el programa y lo abre.

## Crear versión portable para Windows

```powershell
.\package.ps1
```

El resultado de esta versión queda en `dist\0.18.3\AdisDB\AdisDB.exe` e incluye un runtime Java reducido.

La distribución limita el heap a 256 MB y usa renderizado GDI por software para evitar problemas de controladores gráficos en Windows.

## Actualizaciones

Para el usuario final, **Ayuda → Buscar actualizaciones** consulta el canal incorporado al generar el ejecutable. **Canal de actualizaciones (administrador)** solamente se usa para probar o reemplazar ese canal.

El actualizador descarga el paquete de la plataforma en segundo plano, compara su SHA-256 con el manifiesto y solo entonces permite instalarlo. En Windows y en instalaciones macOS por usuario, la instalación se realiza después de cerrar AdisDB y la aplicación vuelve a abrirse.

`package.ps1` genera `dist\update-manifest.json` e incorpora el canal en el ejecutable cuando recibe la dirección pública:

```powershell
.\package.ps1 -UpdateBaseUrl 'https://tu-servidor.example/nexodb'
```

Publica juntos el manifiesto y el ZIP producido. Sin una dirección pública donde alojarlos no existe un canal remoto que la aplicación pueda consultar.

## Conectarse

1. Abre **Nueva conexión**.
2. Elige el motor, completa host, puerto, base de datos y usuario.
3. Para MySQL y MariaDB no necesitas seleccionar ningún archivo: sus controladores oficiales ya están incluidos.
4. Para PostgreSQL, SQL Server, Oracle, SQLite, H2 y MongoDB, AdisDB descarga automáticamente el controlador oficial si falta. También puedes comprobarlo antes con **Verificar / descargar driver**.
5. Escribe la contraseña y pulsa **Probar** o **Guardar y conectar**.

En MySQL puedes dejar **Base / servicio / archivo** vacío. AdisDB conectará al servidor y mostrará en **Objetos** todas las bases, tablas y vistas que el usuario tenga permiso de consultar.

En PostgreSQL también puedes dejar **Base / servicio / archivo** vacío: AdisDB consulta las bases disponibles y permite elegir una antes de cargar sus esquemas y objetos. Para consultar el catálogo utiliza inicialmente `postgres` y, si esa base no existe o no permite la conexión, prueba `template1`. Si el usuario no puede conectarse a ninguna de las dos, debes indicar una base existente a la que sí tenga acceso. PostgreSQL necesita una base inicial para consultar el servidor.

Los campos URL JDBC, clase y archivo del controlador están dentro de **Configuración avanzada**, colapsada por defecto. Para conexiones normales no necesitas modificarlos.

AdisDB usa exclusivamente el usuario y la contraseña escritos en el formulario. El usuario es obligatorio; la contraseña puede quedar vacía y se envía explícitamente como `password=""`. Nunca se sustituyen esos datos por la cuenta activa de Windows. El servidor debe tener una cuenta compatible con esas credenciales.

Si seleccionas **Windows integrada (GSSAPI/SSPI)**, la contraseña deja de enviarse y AdisDB usa deliberadamente las credenciales de la sesión actual de Windows. El campo Usuario continúa identificando la cuenta MariaDB configurada con GSSAPI, por ejemplo `root`.

Los perfiles guardan la configuración, pero no la contraseña. Para SQLite, `Host` puede quedar vacío y en `Base de datos` se indica la ruta del archivo.

## Atajos

- `Ctrl+Enter` o `F5`: ejecutar la selección; sin selección, todas las sentencias del editor.
- `Escape`: cancelar consulta.
- `Ctrl+S`: guardar el archivo SQL; `Ctrl+Shift+S`: guardar como.
- `Ctrl+Shift+E`: exportar el resultado activo, incluido Excel (.xlsx).
- `Tab`: aceptar el autocompletado y continuar al final de la inserción.
- Doble clic en una tabla o vista: generar un `SELECT` limitado.

## Seguridad

Un controlador JDBC es código ejecutable. Usa únicamente controladores descargados de la página oficial del proveedor. Evita ejecutar modificaciones sin una copia de seguridad y usa el modo de solo lectura para conexiones de producción.

## Componente incluido

MySQL Connector/J 26.10.0, publicado por Oracle Corporation bajo GNU GPL v2 con Universal FOSS Exception v1.0. Artefacto `com.mysql:mysql-connector-j:26.10.0`, obtenido de Maven Central y verificado con SHA-256 `cef70caf532833c9ab8f41f74773ce22c08bf503fad215c9c2ee1e9db87e759e`.

MariaDB Connector/J 4.0.0, publicado bajo GNU LGPL 2.1. Artefacto `org.mariadb.jdbc:mariadb-java-client:4.0.0`, verificado con SHA-256 `bb1211dac59ef4c54b7a8ad4755a913d36d2e81b34ca1d4cb9ffa9d5633df01f`.

MariaDB Connector/J 3.5.11 y Waffle-JNA 3.6.0 se incluyen para autenticación integrada SSPI de Windows. El modo normal continúa usando Connector/J 4.0.0 y nunca consulta credenciales del sistema.

FlatLaf 3.7.2, publicado por FormDev bajo Apache License 2.0. Artefacto `com.formdev:flatlaf:3.7.2`, verificado con SHA-256 `917aff3963c88d797d0fd9b9ccbd70f7681c101df9d11c59e2bc7a3a6c0fabf4`.

FlatLaf Extras 3.7.2 y JSVG 2.1.0 renderizan los SVG. Los logotipos de motores proceden de Devicon (MIT) y del proyecto H2; las marcas pertenecen a sus respectivos propietarios y se usan únicamente para identificar el motor seleccionado.

JSch 2.28.0, mantenido por Matthias Wiedemann y colaboradores bajo licencia BSD, proporciona los túneles SSH incluidos en AdisDB. El artefacto `com.github.mwiede:jsch:2.28.0` se verifica con SHA-256 `916f950708937fa1e7813f1e0b6879854e456c10770033dee54fa4df1de73974`.
