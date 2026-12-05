# AdisDB — Hoja de ruta por fases

Este documento separa el estado comprobable del producto de las maquetas y propuestas de diseño. Una fase solo se marca como completada cuando existe código, prueba automatizada y documentación de sus limitaciones.

**Corte actual · 4 de diciembre de 2026.** 0.19.132 publicada, con correcciones locales en la etapa 0. Consulta el [estado de implementación](IMPLEMENTATION_STATUS.md), el [orden de entrega](ADISDB_MASTER_ROADMAP.md) y la [comparativa vigente](docs/COMPARATIVA_IDES_0.19.132.md).

**Nota de auditoría:** el proveedor SQLite crea el archivo temporal antes de abrirlo y el panel de tres vías es redimensionable; el build admite una salida aislada para evitar bloqueos de OneDrive. Estas correcciones tienen pruebas locales, pero no sustituyen la matriz de motores reales.

### Entregado en 0.19.118

- SQLite puede ejecutar el artefacto en un archivo temporal aislado y eliminarlo al finalizar.
- H2, SQLite, MySQL, MariaDB, PostgreSQL, SQL Server y Oracle tienen una ruta de proveedor en la pantalla de sandbox; MongoDB permanece fuera por ser documental.
- La primera ejecución prepara automáticamente el Compose incluido y credenciales aleatorias privadas en `%LOCALAPPDATA%\\AdisDB\\labs`; no exige editar `.env` manualmente.

### Entregado en 0.19.117

- `SandboxProviders` prepara laboratorios temporales de MySQL, MariaDB, PostgreSQL, SQL Server y Oracle usando el Compose fijado en `labs/docker-compose.yml`.
- Cada ejecución usa un proyecto Compose, volumen y credencial de laboratorio independientes; la conexión JDBC nunca es la conexión real de la interfaz.
- El proveedor exige `labs/.env`, valida Docker antes de iniciar, espera el healthcheck y elimina contenedor, red y volumen al terminar.
- La interfaz habilita el flujo cuando el motor tiene proveedor y devuelve instrucciones concretas cuando faltan Docker, `labs/.env` o una contraseña.
- MongoDB no se ofrece para migraciones SQL; mantiene su flujo documental separado.

### Entregado en 0.19.116

- `MigrationEnvironmentPolicy` aplica compuertas distintas para laboratorio, staging y producción.
- Se rechaza la promoción si el perfil o la sesión destino están en solo lectura; la política no ejecuta escrituras de prueba y deja claro que el servidor aún puede negar privilegios.
- Producción exige aprobación de sandbox para cada migración pendiente y la confirmación escrita `PRODUCCION`.
- Un ambiente vinculado no puede sustituir su conexión destino desde la revisión; primero debe desvincularse explícitamente.
- La prueba de contrato cubre normalización de nombres, destino cerrado y aprobación incompleta.

### Entregado en 0.19.115

- El flujo de migraciones lee y valida `approval.json` antes de ejecutar artefactos marcados por Database DevOps.
- El hash del artefacto, el hash de aprobación y el motor de destino se verifican; una modificación o ausencia de aprobación bloquea el plan con detalle visible.
- El panel de migraciones distingue elementos bloqueados y evita el mensaje ambiguo de “no hay pendientes” cuando falta aprobar un sandbox.
- La revisión final enumera las sesiones JDBC abiertas como destinos reales, permite elegir una conexión independiente y vuelve a validar el plan contra ella antes de ejecutar.
- La auditoría registra el destino efectivo y el ambiente seleccionado sin almacenar SQL, datos ni credenciales.
- El verificador de entregas valida el manifiesto STABLE versionado, el SHA-256 del ZIP y el marcador interno de versión.
- La promoción persiste el vínculo ambiente → perfil sin almacenar credenciales y bloquea la ejecución si el perfil vinculado no está abierto.

### Entregado en 0.19.112

- La revisión final del sandbox permite crear una aprobación explícita ligada al contenido exacto de `up.sql`, `down.sql`, `verify.sql` y `metadata.json`.
- La aprobación también queda ligada al motor, entorno, identidad del destino aislado, ejecución del proveedor y huellas estructurales obtenidas.
- Cualquier modificación del artefacto invalida la aprobación; no se habilita una aprobación automática ni se ejecuta SQL desde esta acción.

### Entregado en 0.19.111

- El diálogo de sandbox valida la carpeta antes de habilitar la ejecución.
- `up.sql` y `verify.sql` son obligatorios; `down.sql` se identifica como limpieza compensatoria opcional.
- La pantalla explica el estado del artefacto antes de iniciar una operación sobre el destino aislado.

### Entregado en 0.19.110

- El resultado de la validación del sandbox vuelve al panel Database DevOps y queda visible en el estado de la migración.
- La interfaz distingue “Sandbox aprobado” de “Sandbox no aprobado” y recuerda revisar la evidencia antes de aplicar cambios.
- La ejecución sigue protegida: no se habilita un destino real ni se presenta una validación fallida como autorización de despliegue.

### Entregado en 0.19.109

- Database DevOps informa el avance de la comparación por fases: catálogo, repositorio local, `HEAD`, comparación de objetos y preparación final.
- La barra deja de parecer congelada después de leer el catálogo: muestra porcentaje y una descripción de la fase activa, sin bloquear la ventana.
- La operación en segundo plano conserva cancelación, límite de tiempo y los resultados anteriores si la lectura falla.

### Entregado en 0.19.108

- Database DevOps controla la lectura de catálogo con operación en segundo plano, cancelación y tiempo máximo.
- Los resultados anteriores se conservan cuando una lectura se cancela o supera el límite configurado.

### Entregado en 0.19.107

- Reemplazo protegido de tablas con staging, validación previa de estructura/datos e intercambio controlado por dialecto.
- Los motores sin una operación de intercambio confiable rechazan el reemplazo sin eliminar la tabla existente.
- Prueba de integración H2 para datos nuevos, limpieza y preservación del destino durante la preparación.

### Entregado en 0.19.106

- Política de compatibilidad explícita para copia de tablas: `STRICT`, `COMPATIBLE` y `BEST_EFFORT`.
- Identificación individual del `DEFAULT` rechazado por el motor de destino, con reintento por columna y advertencia auditable.
- Pruebas de regresión para errores MySQL habituales (`created_at`/`updated_at`) y decisiones de transferencia.

### Entregado en 0.19.105

- La copia multimotor reintenta una definición de tabla sin defaults cuando el destino rechaza una expresión heredada y presenta las omisiones al usuario.
- Las columnas numéricas de resultados se alinean a la derecha y quedan cubiertas por una prueba de tipos JDBC.

### Entregado en 0.19.104

- Copia de tablas entre conexiones y motores con traducción de tipos JDBC, tamaños, binarios, temporales y columnas autoincrementales.
- Defaults incompatibles se omiten con advertencia visible; la copia no altera la tabla de origen y mantiene modo de reanudación por clave primaria.
- Prueba automatizada de compatibilidad de DDL y defaults: `TableCopyDialectTest`.

## Fase 1 — Consolidación del núcleo y catálogo

**Estado: iniciada.**

- `SchemaMetadataReader` continúa siendo el lector compatible con las pantallas actuales.
- `MetadataCatalog` añade una representación reutilizable para futuras capas de DevOps, CLI y MCP.
- El catálogo conserva la identidad del motor, producto y controlador, modo de solo lectura, capacidades conocidas, advertencias, objetos normalizados y una huella estructural SHA-256.
- En catálogos de hasta 200 tablas también normaliza claves primarias, claves foráneas e índices.
- En catálogos mayores usa lectura adaptativa y evita consultas por tabla; informa explícitamente que las relaciones detalladas fueron omitidas.
- La lectura no modifica la conexión ni almacena filas de datos.
- La huella es determinista para comparar snapshots y detectar cambios estructurales.
- La identidad normalizada conserva usuario, edición detectable, versión del producto y controlador por conexión.
- El snapshot expone permisos observados sin escritura: lectura de catálogo/objetos, solo lectura efectiva y evidencia de cada observación; la capacidad de escritura queda como `UNKNOWN` cuando no se puede comprobar de forma segura.
- El snapshot expone dependencias estructurales normalizadas. Las claves foráneas se registran cuando la lectura de relaciones está completa; vistas y rutinas se consultan mediante una lectura nativa por catálogo en MySQL/MariaDB, SQL Server, PostgreSQL y Oracle cuando el usuario tiene permisos.

### Criterios verificados

- Lectura de tablas, vistas y columnas mediante JDBC.
- Capacidades específicas según el motor, sin presentar funciones no nativas de SQLite.
- Inmutabilidad del snapshot entregado a las capas superiores.
- Huella estable para el mismo catálogo.

### Entregado hasta 0.19.98

- La comparación de esquemas ya consume pares de catálogos normalizados en modo rápido, manteniendo lecturas paralelas y compatibilidad con la interfaz actual.
- `DatabaseDevOpsPanel` ya consume el catálogo normalizado en modo adaptativo: usa claves e índices en catálogos pequeños y evita consultas por tabla cuando el catálogo supera el umbral.
- `DatabaseDevOpsPanel` muestra advertencias de lectura parcial sin bloquear la interfaz y deja las diferencias estructurales listas para revisión.
- Las relaciones detalladas ya se utilizan para detectar diferencias de claves e índices en el panel Database DevOps cuando están disponibles.
- `MetadataCatalog.readCached` reutiliza snapshots inmutables por sesión durante 15 segundos; el botón de comparación invalida explícitamente el catálogo antes de releer.
- Las lecturas de metadatos respetan la interrupción de la tarea y Database DevOps ofrece cancelación visible sin descartar la comparación anterior.
- PostgreSQL enumera funciones y procedimientos desde `pg_catalog.pg_proc`, conservando la firma de argumentos en el detalle del objeto.
- Oracle enumera funciones y procedimientos desde `ALL_PROCEDURES`; los miembros de packages se clasifican con `ALL_ARGUMENTS`, conservando propietario, subprograma y sobrecarga.
- PostgreSQL y Oracle consultan los catálogos nativos en todos los esquemas visibles para el usuario; la lectura ya no se limita al esquema actual de la conexión y mantiene las restricciones de `pg_catalog`/`ALL_*`.
- El centro de notificaciones usa un panel inferior derecho con área desplazable para las novedades y acciones de actualización siempre accesibles, respetando el área útil del monitor.
- La campana de notificaciones muestra el contador como insignia superpuesta y queda limpia cuando no hay actualizaciones pendientes.
- PostgreSQL enumera bases con `pg_catalog.pg_database` y, al elegir una base distinta, reconstruye la sesión desde el perfil original para conservar el túnel SSH y el contexto correcto.
- MongoDB centraliza URI, límites de lectura, snapshots acotados de bases/colecciones y cancelación cooperativa en el adaptador nativo.
- El menú contextual de las conexiones MongoDB abre el explorador nativo con los datos no secretos precargados.
- Las conexiones MongoDB muestran sus bases disponibles en el explorador y cada base utiliza la carpeta **Colecciones**, sin exponer acciones de ER, índices, claves foráneas o DDL relacional.
- El explorador MongoDB permite lectura MQL nativa con filtro, proyección, ordenamiento, paginación, índices y pipeline de agregación en Extended JSON; las acciones no compatibles no se presentan como SQL.
- Database DevOps coloca el divisor de selección después de realizar el layout para conservar la tabla de cambios y las pestañas de Migración, Rollback y Tres vías visibles.
- PostgreSQL y Oracle cargan las claves foráneas con consultas nativas de catálogo por esquema; se evita el recorrido `getImportedKeys` tabla por tabla durante la generación ER.
- VisualDatabasePanel muestra progreso durante lectura de objetos, generación por lotes y carga de relaciones, sin bloquear la ventana ni añadir diálogos modales.
- Los diagramas grandes ofrecen navegación con Ctrl+Inicio/Ctrl+Fin, desplazamiento con botón central y centrado desde el menú contextual, manteniendo la barra superior compacta.
- Database DevOps conserva visible el área de cambios seleccionables mediante un divisor inicial estable y un ajuste posterior al layout.
- Las pestañas de consulta vuelven a activar sus resultados al cambiar de SQL y recuperan una selección segura para que las acciones de la cuadrícula no queden deshabilitadas tras navegar.
- La prueba del panel de proyectos selecciona el archivo por ruta, no por posición, y permanece estable aunque el proyecto contenga primero archivos internos o carpetas adicionales.
- `MetadataCatalog.EngineIdentity` conserva usuario, edición reconocida en versiones de SQL Server, versión del producto, controlador y estado de permisos sin romper el constructor anterior.
- Las conexiones de solo lectura se registran como `DENIED` para escritura; las conexiones editables no se anuncian como autorizadas para escribir sin un permiso verificable, evitando falsos positivos.
- Database DevOps conserva visible el selector de cambios cuando el layout se calcula después de una lectura asíncrona; la prueba `DatabaseDevOpsPanelTest` cubre el divisor y las filas cargadas.
- `MetadataCatalog.Snapshot.dependencies()` expone edges inmutables con origen, destino, tipo, motor y detalle; las dependencias participan en la huella del catálogo.
- `MetadataDependencyReader` realiza consultas set-based por motor y degrada a advertencia cuando el controlador o los permisos no exponen el catálogo nativo.
- `MetadataDependencyReaderTest` verifica los contratos de consulta de MySQL/MariaDB, SQL Server, PostgreSQL y Oracle, además de la ausencia explícita de dependencia programable en SQLite.
- La identidad de SQL Server intenta leer la edición con `SERVERPROPERTY('Edition')` sin alterar la sesión y conserva la detección JDBC si el catálogo nativo está restringido.
- La cuadrícula de resultados conserva el modo de edición elegido después de refrescar tras una inserción; así las acciones de eliminar, modificar y guardar no se desactivan por reconstruir el modelo.
- `QueryGridIntegrationTest` cubre la secuencia inserción → refresco → selección → eliminación y vuelve a pasar en la compilación 0.19.88.
- Los resultados de consulta verifican que el catálogo actual coincida con el catálogo en el que fueron obtenidos; conteos, filtros, paginación y precarga se cancelan al cambiar de base y muestran una indicación clara para volver a ejecutar.
- Las páginas virtuales pendientes se cancelan al retirar una cuadrícula, evitando que una consulta antigua conserve la conexión ocupada mientras se abre otra.
- El diagnóstico de rendimiento usa `IconFactory.INFO`, evitando glifos dependientes de la fuente que aparecían como rectángulos.
- Los controles de paginación, acciones de resultados, búsquedas y selección de archivos usan iconos vectoriales semánticos; Database DevOps muestra iconos específicos para tablas, vistas, índices y objetos programables.
- El Explorador de objetos abre con un ancho compacto de 260–280 px; el usuario puede ampliarlo arrastrando el separador y los espacios antiguos se normalizan al abrirse.
- `MetadataCatalog.ReadOptions` expone modos `FAST`, `ADAPTIVE`, `FULL`, `INCREMENTAL`, `ON_DEMAND` y `SNAPSHOT`; `FULL` no omite relaciones e índices por superar 200 tablas y tiene una prueba con 201 objetos.
- `SchemaMetadataReader` usa `PRAGMA table_xinfo` para SQLite y conserva columnas generadas y ocultas en el snapshot; `SQLiteMetadataReaderTest` lo verifica contra un archivo SQLite real.
- `DatabaseAdapter`/`DatabaseAdapters` centralizan el consumo del catálogo y los probes de administración existentes; Database DevOps ya usa esta frontera sin afirmar paridad DDL universal.
- `MetadataCatalog.Snapshot` conserva objetos nativos observados de PostgreSQL, Oracle y SQL Server junto con sus capacidades, huella y advertencias de permisos; los grupos no inspeccionados no se anuncian como evidencia.
- `MetadataCatalog.Snapshot.coverage()` y `objectState(...)` distinguen explícitamente área completa, incompleta, no inspeccionada, sin permisos y no soportada; un nombre ausente solo se clasifica como inexistente cuando el área quedó completa.
- Las matrices `docs/TEST_MATRIX.md` y `docs/PROFESSIONAL_PARITY_MATRIX.md` separan estado de implementación, nivel de verificación, evidencia y bloqueos.
- El divisor de Database DevOps se recupera si una carga asíncrona o un cambio de tamaño colapsa la tabla de cambios; el ajuste manual del usuario se conserva cuando ambos paneles siguen visibles.
- La primera página de una consulta truncada no se vuelve a cargar automáticamente: las páginas siguientes se solicitan bajo demanda, evitando duplicar lecturas y reduciendo la contención de la conexión.
- `QuerySafetyTest` pasa cinco veces consecutivas tras el ajuste, además de `QueryGridIntegrationTest` y `DatabaseDevOpsPanelTest`.

### Pendiente real de esta fase

- Registrar versión, edición y permisos reales por conexión.
- Completar cancelación visible y recuperación de catálogos grandes.
- Ampliar la cobertura de dependencias de vistas, procedimientos y funciones con pruebas reales por versión y permisos; la ruta set-based ya está disponible para los motores compatibles.
- Exponer estos estados en la UI de comparación y en la CLI/MCP, conservando el detalle de permiso o limitación del controlador.

## Fase 2 — Comparación base ↔ repositorio

**Estado: iniciada.**

- `SchemaRepositoryReader` convierte archivos de `schema/` en objetos normalizados y calcula huellas estructurales.
- `DatabaseDevOpsPanel` compara tablas por columnas normalizadas y distingue `Sin cambios`, `Modificado`, `Solo base` y `Solo repositorio`.
- El lector del repositorio también reconoce claves primarias, claves foráneas e índices declarados en `CREATE TABLE`.
- Las tablas pequeñas comparan columnas, valores predeterminados, claves e índices con el catálogo de la base; las bases grandes informan cuando el modo rápido omite relaciones.
- La acción de diseñar migración genera `up.sql`, `down.sql`, `verify.sql` y `metadata.json`; las operaciones destructivas quedan como rollback revisable.
- Las definiciones de procedimientos, vistas y otros objetos permanecen como revisión de DDL hasta que exista introspección comparable por motor.
- Las diferencias de alto riesgo no generan `DROP` automático.

### Entregado hasta 0.19.78

- La comparación normaliza columnas, valores predeterminados, claves e índices en el modo soportado por cada catálogo.
- El lector del repositorio reconoce los objetos declarados en `schema/` y calcula huellas estructurales.
- La acción de diseñar migración genera `up.sql`, `down.sql`, `verify.sql` y `metadata.json` para revisión.
- Las operaciones destructivas y las diferencias de alto riesgo quedan visibles para confirmación; no se aplican automáticamente.
- La selección de cambios queda visible en el área superior del panel y el detalle de migración/rollback permanece en el área inferior.

### Pendiente real de esta fase

- Ampliar la normalización de expresiones de `DEFAULT`, tipos y nombres calificados por dialecto.
- Generar SQL seguro específico para cada motor, incluyendo advertencias de operaciones destructivas.
- Añadir pruebas con proyectos reales y diferencias entre dialectos.

### Verificación actual

- `MetadataCatalogTest`: identidad, capacidades, huella e inmutabilidad.
- `SchemaMetadataReaderTest`: catálogo grande con lectura adaptativa y selección de objetos.
- `SchemaRepositoryReaderTest`: columnas, claves e índices declarados en el repositorio.
- `ComparisonWindowTest`: selección real de objetos y comparación sin incluir casillas no seleccionadas.
- Compilación completa con `build.ps1` sin errores.
- `QueryTabsTest` y `SqlProjectPanelTest` pasan de forma dirigida con JDK 17 y modo headless; la batería completa debe repetirse con sesión gráfica para cubrir ventanas nativas y temas.

## Fase 3 — Comparación de tres vías

**Estado: iniciada.**

- `ThreeWaySchemaDiff` compara la base conectada, el estado comprometido en `HEAD` y el árbol de trabajo local.
- Distingue estados sincronizados, cambios locales, cambios del repositorio, objetos exclusivos y conflictos.
- Los conflictos se muestran como revisión de alto riesgo y quedan excluidos del diseño automático de migraciones.
- La lectura de `HEAD` es de solo lectura y no hace checkout, merge ni ejecución SQL.
- Database DevOps incorpora la señal de tres vías cuando el proyecto tiene Git inicializado.
- Database DevOps incorpora una pestaña de revisión con tres fuentes visibles: base conectada, repositorio/`HEAD` y espacio local.
- La comparación conserva los resultados mientras actualiza, muestra progreso de lectura y mantiene visible la tabla de selección junto al SQL/rollback mediante un área dividida.
- La revisión permite registrar por objeto si se usará la base, el repositorio o el espacio local; esta decisión todavía no ejecuta SQL ni modifica el repositorio.
- Las resoluciones registradas se respetan en la vista previa y en `up.sql`; `metadata.json` conserva el origen elegido y un conflicto sin resolver no entra en el diseño.
- Las eliminaciones se atribuyen al repositorio o al espacio local solo cuando el otro lado aún coincide con la base; si ambos lados divergen, el estado queda como conflicto de revisión.

### Pendiente de esta fase

- Integrar la confirmación final con el despliegue controlado y el diff revisable por ambiente.
- Comparar cambios locales de procedimientos, vistas y funciones con introspección específica por motor.
- Añadir una prueba de integración por rama y merge; la clasificación de archivo eliminado ya cuenta con cobertura unitaria para eliminación local, eliminación del repositorio y conflicto.

## Fase 3.1 — Diagramas ER sin superposición

**Estado: iniciada.**

- `DiagramLayout` distribuye las tarjetas en filas con alturas reales y separación fija, evitando que tablas grandes monten las siguientes.
- El generador completo reorganiza las tarjetas al terminar la carga por lotes, incluso con cientos de tablas.
- El borde de las tarjetas se redujo a un tratamiento más sutil, conservando los colores por tabla y la legibilidad de las relaciones.
- Se verificó la distribución con 901 tarjetas sin intersecciones.

## Fase 3.2 — Entrega y licenciamiento visibles

**Estado: iniciada.**

- Las actualizaciones automáticas se anuncian en un centro de notificaciones no modal con contador en la barra inferior y acciones para revisar, descartar o instalar.
- La publicación distingue los canales `NIGHTLY`, `BETA` y `STABLE`; cada manifiesto declara su canal y los dos canales de prueba se aíslan en `dist/channels`. La promoción remota y las pruebas de aceptación por canal siguen pendientes.
- La licencia activa se presenta como información de cliente, identificador, inicio, vencimiento y tiempo restante; cargar una licencia nueva queda como acción explícita y admite archivo o código.
- El actualizador mantiene la verificación SHA-256 y el flujo de instalación existente.
- La apariencia general adopta una paleta inspirada en Visual Studio 2026 para modo claro y oscuro, sin cambiar la distribución de paneles, pestañas ni divisores.
- Los botones de confirmación conservan contraste legible cuando reciben el foco del teclado, tanto en modo claro como oscuro.
- Los botones deshabilitados mantienen una apariencia diferenciada pero legible; ya no dependen del hover para que se vea su texto, incluidos diálogos de actualización y confirmación.
- El centro de notificaciones se presenta como un panel lateral flotante y el detalle de una actualización como una ventana central con novedades, integridad y acciones de instalación.

### Pendiente

- Persistir notificaciones editoriales y preferencias de lectura.
- Añadir firma verificable del manifiesto además del hash del paquete.
- Probar la actualización completa en Windows, macOS y Linux con permisos restringidos.
- Persistir preferencias visuales más detalladas y contrastarlas con una revisión visual en los tres sistemas.

## Fase 4 — Migraciones, rollback y sandbox

**Estado: iniciada.**

- La comparación visual genera el paquete completo de revisión dentro de `V<versión>__<descripción>/`: `up.sql`, `down.sql`, `verify.sql` y `metadata.json` con huellas SHA-256, motor y origen.
- El descubridor acepta tanto ese formato de carpeta como las migraciones planas existentes (`V...__descripcion.sql` y sus auxiliares), sin convertir `down`, `verify` ni `metadata` en migraciones ejecutables.
- La ejecución mantiene validación de dependencias, checksum, transacciones cuando el motor las admite y cancelación.
- `MigrationSandboxService` ejecuta el artefacto en una conexión proporcionada por el llamador y exige que esté marcada como aislada; nunca abre ni reutiliza una conexión de producción.
- El sandbox ejecuta `up.sql`, `verify.sql` y `down.sql` opcional con progreso y cancelación cooperativa, conserva evidencia del motor/controlador y calcula huellas estructurales JDBC antes y después.
- Database DevOps ya genera verificaciones que devuelven una fila solo cuando la tabla o vista existe; una respuesta vacía bloquea la aprobación del sandbox.
- La limpieza se clasifica como `COMPENSATING` cuando existe `down.sql`; la ausencia del script se informa como `MANUAL` y no se presenta como reversión automática.
- `MigrationSandboxServiceTest` verifica el flujo completo contra un H2 en memoria real, el rechazo de un destino no aislado y la cancelación.

### Pendiente

- Integrar el resultado de `MigrationSandboxService` en el diálogo visual de diseño antes de aplicar.
- Ejecutar `verify.sql` en sandboxes temporales reales de MySQL/MariaDB, PostgreSQL, SQL Server y Oracle, con versiones y permisos documentados.
- Añadir rollback por dependencias y validación de objetos existentes en destino.
- Probar el paquete generado en versiones y permisos reales de cada motor.

### Entregado en 0.19.102

- La prueba de laboratorio H2 confirma aplicación, verificación, limpieza compensatoria, recuperación de la huella estructural y restauración de la conexión.
- La documentación operativa y sus límites están en [docs/MIGRATION_SANDBOX.md](docs/MIGRATION_SANDBOX.md).

### Entregado en 0.19.103

- Database DevOps incorpora el flujo visual **Validar sandbox** para seleccionar el artefacto generado y mostrar el estado del laboratorio; si no existe un proveedor aislado inyectado, la acción se mantiene deshabilitada y explica el motivo.
- `MigrationSandboxService` bloquea entornos de producción aunque el destino se marque accidentalmente como aislado y redacta secretos de la URL JDBC en la evidencia.
- El ciclo de apariencia usa pestañas seguras durante reconstrucciones del tema; las pestañas de consulta evitan la carrera de `BasicTabbedPaneUI` sin mover los paneles del espacio de trabajo.
- Evidencia: `MigrationSandboxServiceTest` (H2 real), `AppearanceTest` y la batería completa de pruebas de 0.19.102; la matriz de motores reales sigue pendiente.
- Se añadió `labs/docker-compose.yml` y `docs/REAL_ENGINE_LABS.md` con versiones fijadas y perfiles separados. Los motores reales se mantienen `BLOCKED` hasta disponer de Docker y secretos locales de laboratorio.
- **Validar sandbox** usa `SandboxProviders.h2InMemory` para H2, `SandboxProviders.sqliteFile` para SQLite y `SandboxProviders.dockerCompose` para MySQL, MariaDB, PostgreSQL, SQL Server y Oracle. La integración del proveedor está entregada; la ejecución por versión, edición y permisos permanece pendiente cuando Docker esté disponible.

## Orden de trabajo siguiente

### Trabajo de catálogo entregado en 0.19.101 (publicación remota pendiente)

- El adaptador JDBC de MySQL/MariaDB ya recorre procedimientos, funciones, triggers y eventos mediante `INFORMATION_SCHEMA` cuando se solicita un snapshot distinto de `FAST`; el filtro usa la base/esquema efectivo de la conexión y conserva el estado de cobertura del grupo.
- SQLite ya recorre sus triggers de usuario desde `sqlite_master` en snapshots no `FAST`; se excluyen nombres internos `sqlite_%` y el resultado conserva un orden determinista.
- Los adaptadores JDBC ya exponen el grupo `SCHEMAS` mediante `DatabaseMetaData.getSchemas()` y lo incorporan a snapshots de MySQL/MariaDB, PostgreSQL, Oracle y SQL Server; un controlador que no implemente la sobrecarga moderna usa el fallback JDBC sin inventar esquemas.
- `MysqlNativeCatalogTest` comprueba el contrato SQL y la frontera de capacidades sin presentar un servidor simulado como evidencia de producción. Falta ejecutar el recorrido contra MySQL y MariaDB reales con usuarios de solo lectura, permisos de rutina y Event Scheduler habilitado/deshabilitado.
- `SqliteNativeCatalogTest` comprueba la consulta nativa de triggers; falta verificar archivos reales con triggers temporales, bases adjuntas y permisos de lectura.
- `SchemaCatalogAdapterTest` verifica la normalización y el ordenamiento de los esquemas devueltos por JDBC.
- MySQL/MariaDB, PostgreSQL y Oracle ya exponen un grupo profesional `PARTITIONS`: se listan particiones de tabla con su propietario, tabla padre y posición o método cuando el catálogo del motor lo permite. La consulta es de solo lectura y excluye la fila resumen de tablas no particionadas.
- `PartitionCatalogAdapterTest` verifica las tres consultas nativas, los filtros por esquema/propietario, el orden determinista y la matriz teórica de capacidades. Falta ejecutar laboratorios reales con subparticiones, particiones multinivel, intervalos y permisos restringidos.
- Esta mejora forma parte del paquete local `0.19.101`; la publicación remota queda pendiente de la revisión y del `add/commit/push` del usuario.

La siguiente secuencia es deliberada y coincide con las prioridades del producto:

1. Integrar la evidencia del sandbox en el flujo visual de diseño y revisión de migraciones.
2. Ejecutar laboratorios del sandbox y del catálogo por versión, edición y permisos de cada motor.
3. Completar los adaptadores específicos de PostgreSQL, MongoDB y Oracle.
4. Llevar la comparación de tres vías a una vista de tres paneles con resolución explícita.
5. Mejorar auto-organización, navegación, cancelación y cierre de diagramas con más de 500 tablas.
6. Completar la administración avanzada de SQL Server.
7. Añadir CI/CD real con despliegues controlados, secretos externos y auditoría.
8. Mejorar autocompletado, refactorización e inspecciones SQL por dialecto.

## Fase 5 — CLI y MCP Server

Pendiente. Reutilizará los servicios del núcleo con JSON estructurado, cancelación, timeouts, permisos, auditoría y aislamiento de secretos.

## Fases posteriores

Database Intelligence, Impact Analyzer, Time Machine, Performance Advisor, Health Center, gobierno de datos, SQL Testing Studio, CI/CD completo y nuevos conectores se implementarán después de estabilizar las fases anteriores.

## Regla de verificación

Las imágenes de referencia orientan el diseño visual. No se utilizan para declarar una capacidad como implementada. La matriz por motor y las pruebas reales por versión, edición y permisos son la autoridad funcional.
