# Matriz de paridad profesional

## 0.19.214 · Estado comparativo vigente

**Madurez global de AdisDB: 8,10/10.** Las notas por referente corresponden a cinco recorridos concretos de AdisDB con hasta dos puntos cada uno. La comparación integral requeriría repetir las mismas tareas, permisos, datos y hardware con cada producto. Compass y Redis Insight conservan cobertura descriptiva hasta contar con una batería equivalente. [Rúbrica global](../ADISDB_EXCELLENCE_SCORECARD.md) · [Evidencia técnica](TEST_MATRIX.md)

| Referente | Nota de los recorridos | Evidencia de AdisDB | Brecha principal |
|---|---:|---|---|
| SQLyog Ultimate | 10/10 | Copia relacionada, comparación y tareas programadas de MySQL y MariaDB, con comprobación de permisos del destino al crear tablas y reanudar. [Pruebas](TEST_MATRIX.md#en-desarrollo--creación-programada-y-permisos-de-mysql-y-mariadb) | Sincronización con más combinaciones de claves y recuperación bajo carga y latencia. [Webyog](https://sqlyogkb.webyog.com/article/157-starting-database-synchronization) |
| Navicat Premium | 10/10 | Transferencia programada y reanudable entre MySQL y PostgreSQL, con restauración planificada y revisión obligatoria tras revocar un rol o un permiso directo necesario en PostgreSQL. [Pruebas](TEST_MATRIX.md#en-desarrollo--permisos-directos-en-migraciones-programadas) | Conversión de rutinas y tipos específicos del proveedor y más rutas de restauración por edición. [Navicat](https://www.navicat.com/en/products/data-transfer?product=navicat-premium) |
| DBeaver Ultimate | 10/10 | Comparación de resultados y escritura selectiva en MySQL y PostgreSQL. Tarea reutilizable en SQL Server. Las recetas H2 y SQLite verifican permisos y destino antes de escribir. [Pruebas de H2](TEST_MATRIX.md#en-desarrollo--permisos-en-migraciones-programadas-de-h2) · [Pruebas de SQLite](TEST_MATRIX.md#en-desarrollo--identidad-y-escritura-en-migraciones-de-sqlite) | Más combinaciones de motores con escritura revisada y automatización reutilizable. [DBeaver](https://dbeaver.com/docs/dbeaver/Data-compare/) |
| DataGrip | 10/10 | Inspecciones, navegación, firmas y refactorización revisada en el recorrido acotado. PostgreSQL verificó el DDL del renombrado de una sobrecarga elegida a partir de una llamada polimórfica. SQL Server verificó tipos espaciales y jerárquicos y renombrado entre bases con scripts separados de instalación y retiro. [Firmas PostgreSQL](TEST_MATRIX.md#en-desarrollo--firmas-polimórficas-en-postgresql) · [Tipos SQL Server](TEST_MATRIX.md#en-desarrollo--tipos-espaciales-y-jerárquicos-de-sql-server) · [Renombrado SQL Server](TEST_MATRIX.md#en-desarrollo--renombrado-entre-bases-de-sql-server) | Más conversiones, refactorización en otras clases de rutinas y cobertura adicional de SQL dinámico. [JetBrains](https://www.jetbrains.com/help/datagrip/project-analysis.html) |
| dbForge Studio for MySQL | 10/10 | Comparación, aprobación, sincronización, informe auditable y restauración automatizada por CLI. | Repetir con más formas de claves y objetos, y verificar un escenario de deriva representativo en ambos productos. [Devart](https://docs.devart.com/studio-for-mysql/comparing-and-synchronizing-data-in-databases/comparing-data-through-cmd.html) |
| SQL Server Management Studio | 10/10 | Consulta, restauración lógica, Query Store y control de trabajos existentes con un rol acotado. AdisDB también verifica los permisos de las migraciones programadas antes de escribir. [Pruebas](TEST_MATRIX.md#en-desarrollo--permisos-directos-en-migraciones-de-sql-server) | Creación y configuración más amplia de trabajos, alertas y operadores de Agent. [Microsoft](https://learn.microsoft.com/en-us/ssms/agent/sql-server-agent) |
| Oracle SQL Developer | 10/10 | Catálogo PDB, planes, Data Pump y depuración PL/SQL en Oracle Free. La copia relacionada, interactiva o programada, comprueba permisos y cuota al crear en un esquema ajeno y conserva referencias compuestas a claves únicas. [Copia interactiva](TEST_MATRIX.md#en-desarrollo--permisos-en-la-copia-interactiva-de-oracle) · [Relaciones](TEST_MATRIX.md#en-desarrollo--relaciones-a-claves-únicas-en-oracle) | Repetir los recorridos con permisos restringidos en una edición de laboratorio autorizada. [Oracle](https://docs.oracle.com/en/database/oracle/sql-developer/24.3/rptug/sql-developer-concepts-usage.html) |
| MySQL Workbench | 10/10 | Diseño estructural de tablas, migración dirigida y diagnóstico con Performance Schema. | Modelado y sincronización de modelos completos y más migraciones objeto por objeto. [MySQL](https://dev.mysql.com/doc/workbench/en/wb-migration.html) |
| pgAdmin 4 | 10/10 | Roles, RLS de lectura, publicación, mantenimiento y monitor con permisos limitados. | Políticas de escritura y más escenarios de administración, replicación lógica y mantenimiento. [pgAdmin](https://www.pgadmin.org/docs/pgadmin4/latest/rls_policy_dialog.html) |
| MongoDB Compass | Cobertura parcial | Reemplazo revisado, constructor de agregación y TLS. | Edición por campo, previsualización por etapa y pruebas de más topologías. [MongoDB](https://www.mongodb.com/docs/compass/create-agg-pipeline/) |
| Redis Insight | Cobertura parcial | Búsqueda por cursor, valores tipados, TTL, ACL, TLS y edición revisada de valores de texto en 0.19.214. | Edición de colecciones y del vencimiento, administración ACL, Cluster y Sentinel. [Redis](https://redis.io/docs/latest/operate/redisinsight/) |

## En desarrollo · MongoDB Compass y Redis Insight

| Referente | Capacidad de AdisDB | Cobertura pendiente |
|---|---|---|
| MongoDB Compass | Reemplazo revisado por `_id` con JSON extendido y comprobación del documento. Constructor de etapas y TLS con CA privada. | Edición por campo, comparación documental, previsualización por etapa y ensayos de otras topologías. [Compass](https://www.mongodb.com/docs/compass/create-agg-pipeline/) |
| Redis Insight | Exploración con patrón y cursor, base lógica, ACL, tipos, TTL, vista previa y TLS con CA privada. | Edición de valores y TTL, administración de ACL y recorridos en clúster y Sentinel. [Redis Insight](https://redis.io/docs/latest/operate/redisinsight/) |

## En desarrollo · Revisión del destino y del rollback en Database DevOps

AdisDB comprueba que el rollback recupere la huella estructural y vuelve a comprobar el esquema del destino antes de desplegar. La verificación se extiende a los cambios de definición y estado de los objetos programables visibles. Queda probar `apply` contra una base de staging separada del runner. [Pruebas](TEST_MATRIX.md#en-desarrollo--validación-de-objetos-programables)

El recibo de promoción vincula revisión, compilado, aprobación, destino y auditoría. GitHub Actions ejecutó el flujo en `staging` con PostgreSQL desechable y TLS. Los recibos permiten verificar los bloqueos y comprobar que el reintento aplicó cero migraciones. [Pruebas](TEST_MATRIX.md#019211--ensayo-alojado-en-staging)

## En desarrollo · Cobertura de la inspección frente a DataGrip

El editor diferencia las sugerencias de lectura de los destinos de `UPDATE` con alias. También comprueba la cantidad de columnas de inserciones con CTE y asignaciones agrupadas en los dialectos probados. En SQL Server sigue columnas de escritura a través de subconsultas en `FROM` y detecta colisiones con campos calculados. Quedan más expresiones, fuentes de forma variable y recorridos de otros dialectos. [Pruebas](TEST_MATRIX.md#en-desarrollo--tablas-derivadas-en-cte-de-escritura-de-sql-server)

MySQL y MariaDB verificaron que las sugerencias respetan los permisos de lectura, inserción y actualización de la sesión y responden a los cambios de rol. Si la definición queda incompleta para la cuenta, la inspección conserva las comprobaciones que puede sustentar. [Pruebas](TEST_MATRIX.md#en-desarrollo--autocompletado-e-inspección-de-catálogo-en-mysql-y-mariadb)

SQL Server LocalDB verificó el autocompletado en el esquema del usuario, permisos por columna, cambios de permiso y tablas temporales. La inspección declara cobertura parcial cuando la conexión auxiliar tiene otra identidad. [Pruebas](TEST_MATRIX.md#en-desarrollo--autocompletado-e-inspección-de-catálogo-en-sql-server)

PostgreSQL verificó sugerencias de columnas con tablas homónimas y temporales, cambios en permisos durante la sesión y listas de destino de `INSERT` y `UPDATE`. Queda ampliar la resolución contextual en otros motores. [Pruebas](TEST_MATRIX.md#en-desarrollo--autocompletado-de-catálogo-en-postgresql)

AdisDB comprueba la cantidad de valores y las columnas repetidas de `INSERT` según el motor. En PostgreSQL, usa el orden de esquemas de la consulta y los permisos por columna de la operación. La cobertura avanzada incluye todavía tareas pendientes de validación en otros dialectos. [Pruebas](TEST_MATRIX.md#en-desarrollo--inspección-de-escrituras-y-contexto-postgresql)

El informe de AdisDB distingue los hallazgos confirmados de lo que queda por inspeccionar debido al catálogo, los límites de análisis o el tipo de sentencia. Sigue pendiente ampliar la cobertura avanzada por dialecto. La 0.19.213 completó los recorridos gráficos de navegación en Linux y macOS. [Pruebas](TEST_MATRIX.md#019213--navegación-a-incidencias-en-escritorio)

## En desarrollo · Inspecciones simultáneas frente a DataGrip

Cada consulta mantiene su propia tarea de análisis y muestra los errores de análisis junto a su informe. La prueba del editor en MySQL y MariaDB comprueba el salto a la sentencia y la invalidación de la posición al editar. La 0.19.213 completó la prueba gráfica de navegación en Linux y macOS. [Pruebas](TEST_MATRIX.md#019213--navegación-a-incidencias-en-escritorio)

## En desarrollo · Navegación de inspecciones frente a DataGrip

AdisDB incorpora un informe de inspección por consulta con salto al identificador mediante Intro o doble clic. Windows verificó la navegación con Unicode y la desactivación al editar el texto analizado. La 0.19.213 añadió evidencia en las plataformas restantes y SQL Server LocalDB. [Pruebas](TEST_MATRIX.md#019213--navegación-a-incidencias-en-escritorio)

## En desarrollo · Rendimiento de catálogos grandes

AdisDB verificó la lectura de 5.000 tablas y transferencias de 10.002 filas con PostgreSQL, MySQL y MariaDB. El análisis de transacciones deja de ejecutarse durante la lectura de metadatos. En PostgreSQL, el p95 de la instantánea completa bajó de 7,47 s a 1,97 s frente al JAR anterior. [Mediciones](PERFORMANCE_BENCHMARKS.md#línea-base-de-catálogo-y-transferencia)

## En desarrollo · Recuperación de transferencias bajo carga

Para los recorridos de transferencia frente a Navicat, DBeaver, SQLyog y dbForge, AdisDB comprobó la recuperación de 50.002 filas por motor en PostgreSQL, MySQL y MariaDB. Los ensayos combinaron cuentas limitadas, un corte de red, cancelación bajo bloqueo y lecturas simultáneas. Cada repetición insertó cero filas y verificó 25.001 relaciones. MySQL y MariaDB redujeron los viajes de red con inserciones de varias filas. La mejora eleva la rúbrica global a **7,70/10**. Quedan pendientes mediciones comparables entre productos. [Mediciones](PERFORMANCE_BENCHMARKS.md#transferencias-por-lotes-con-latencia) · [Evaluación](../ADISDB_EXCELLENCE_SCORECARD.md)

## En desarrollo · Refactorización de funciones desde columnas

El flujo de editor frente a DataGrip amplía la navegación y el renombrado por firma en PostgreSQL. Distingue sobrecargas cuando el argumento es una columna calificada y señala las referencias dinámicas que requieren revisión. Siguen pendientes más expresiones y otros motores. [Pruebas](TEST_MATRIX.md#en-desarrollo--renombrado-validado-con-columnas-postgresql)

## 0.19.207 · Firmas SQL en tres catálogos

Frente al editor de DataGrip, se amplía la evidencia con tipos de alias en SQL Server y colecciones en Oracle, además de la navegación y el renombrado por firma en PostgreSQL. La refactorización de rutinas en otros motores y el SQL dinámico conservan cobertura pendiente. [Pruebas](TEST_MATRIX.md#019207--firmas-sql-y-distribución)

## En desarrollo · Navegación y renombrado por firma frente a DataGrip

El proyecto puede distinguir una sobrecarga de PostgreSQL para navegar a su archivo, buscar sus usos y preparar un cambio de nombre con SQL de revisión. En Oracle, la ayuda de firmas distingue colecciones de esquema homónimas por su identidad de catálogo y conserva los nombres entrecomillados. Sigue pendiente extender el renombrado por firma a otros dialectos. [Pruebas](TEST_MATRIX.md#en-desarrollo--renombrado-por-firma-y-colecciones-de-oracle)

## 0.19.206 · Firmas con tipos compuestos frente a DataGrip

La ayuda de firmas amplía su cobertura en PostgreSQL a campos anidados y dominios sobre arreglos. La prueba nativa verificó la identidad de tipo con permisos por columna. Siguen pendientes la resolución de tipos complejos en más dialectos y la refactorización por firma. [Pruebas](TEST_MATRIX.md#019206--tipos-compuestos-de-postgresql)

## 0.19.203 · Ordenación de operaciones de conjunto

La mejora del editor frente a DataGrip cubre el nombre de las columnas disponibles en el ORDER BY global de consultas combinadas. PostgreSQL comprobó el comportamiento con resultados reales. La evaluación ampliada conserva **7,32/10** hasta completar los recorridos de catálogo, refactorización y distribución pendientes. [Pruebas](TEST_MATRIX.md#019203--editor-sql-y-actualización-de-escritorio)

## En desarrollo · Argumentos de funciones y recuperación a escala

Frente a DataGrip, AdisDB ahora inspecciona referencias de columnas usadas como argumentos simples y mantiene el ámbito correcto en CTE y uniones. Frente a Navicat, DBeaver, SQLyog y dbForge, amplía la evidencia de recuperación con interrupciones a partir de 50.002 filas. La nota global documentada del candidato sigue en **7,32/10**. [Pruebas](TEST_MATRIX.md#en-desarrollo--argumentos-sql-y-recuperación-con-50002-filas)

## En desarrollo · Madurez del candidato

El candidato local sobre 0.19.202 obtiene **7,32/10** en la evaluación global. Incorpora una evaluación inicial de IA con Vicky y recupera transferencias después de un corte TCP en Oracle Free y SQL Server Developer. Los cinco recorridos históricos de cada herramienta mantienen el alcance y la evidencia registrados en sus entregas. [Madurez](../ADISDB_EXCELLENCE_SCORECARD.md) · [Pruebas](TEST_MATRIX.md#en-desarrollo--calidad-de-ia-y-recuperación-tras-un-corte)

## En desarrollo · Sobrecargas en PostgreSQL

AdisDB amplía su cobertura frente a DataGrip con arreglos de enteros y dominios, parámetros variádicos y conversiones de precisión en PostgreSQL. Queda ampliar la inferencia de expresiones complejas a más dialectos y la navegación y refactorización por firma. [Evidencia](TEST_MATRIX.md#en-desarrollo--firmas-sql-red-y-macos)

## En desarrollo · Navegación frente a DataGrip

El proyecto SQL puede seguir con **F12** una referencia a una tabla o vista hasta su estructura en el catálogo activo. Se conserva la prioridad de la definición en archivos y se comprueba el acceso con un rol restringido en PostgreSQL. Queda ampliar la resolución de nombres sin esquema, los tipos complejos, las sobrecargas y la navegación de rutinas por firma. [Pruebas de AdisDB](TEST_MATRIX.md#en-desarrollo--navegación-al-catálogo)

## 0.19.202 · Primera conexión y revisión en equipo

La madurez ponderada de AdisDB se mantiene en **7,26/10**. La entrega suma una demostración SQLite, conexión guiada, importación básica de perfiles y un informe de ensayo listo para revisión. En Windows, la prueba automatizada con un perfil limpio completó el recorrido en 17,3 segundos e incluyó la descarga inicial verificada del controlador. Queda medir el recorrido con usuarios nuevos. Las notas de 10/10 en las secciones siguientes corresponden a cinco flujos delimitados por referente. Sigue pendiente una comparación directa con los mismos datos, permisos y hardware. [Madurez](../ADISDB_EXCELLENCE_SCORECARD.md) · [Pruebas](TEST_MATRIX.md#019202--primeros-pasos)

| Referente | Dónde mejora AdisDB 0.19.202 | Brecha competitiva |
|---|---|---|
| DBeaver Ultimate | El asistente acepta perfiles TCP básicos de DBeaver y pgAdmin, con vista previa y solo lectura. | DBeaver documenta más formatos de importación y conserva ventaja en controladores, conexiones avanzadas y tareas de transferencia por motor. [Importación de DBeaver](https://dbeaver.com/docs/dbeaver/How-to-import-Connections-from-External-Tools/) |
| Navicat Premium | La conexión guiada lleva a una primera consulta y a la comparación de dos tablas. | Falta extender las conversiones de tipos y rutinas, los destinos de transferencias programadas y el modelado. [Transferencias](https://www.navicat.com/en/products/data-transfer?product=navicat-premium) |
| DataGrip | El ejemplo y los accesos rápidos facilitan la primera sesión. | Siguen pendientes la resolución de más sobrecargas y tipos complejos y el renombrado entre archivos y catálogos. [Introspección](https://www.jetbrains.com/help/datagrip/introspection.html) |
| SQLyog Ultimate y dbForge Studio for MySQL | El informe de ensayo vincula el SQL ejecutado, sus aserciones y un comando de repetición. | La sincronización programada sigue requiriendo un ensayo directo con latencia, claves compuestas y fallos, además de mayor cobertura de objetos del motor. [Webyog](https://sqlyogkb.webyog.com/article/157-starting-database-synchronization) · [Devart](https://docs.devart.com/studio-for-mysql/comparing-and-synchronizing-database-schemas/comparing-schemas-through-cmd.html) |
| MySQL Workbench y pgAdmin 4 | Los accesos guiados facilitan la comparación inicial. El importador de pgAdmin acepta perfiles TCP básicos. | Falta profundizar el modelado MySQL y repetir la administración y el diagnóstico PostgreSQL por versión y permisos. [Workbench](https://dev.mysql.com/doc/workbench/en/) · [pgAdmin](https://www.pgadmin.org/features/) |
| SQL Server Management Studio y Oracle SQL Developer | El informe estandariza la revisión del SQL ensayado. | Faltan recuperación nativa y mayor cobertura de Agent en SQL Server, y ensayos de administración de Oracle en más ediciones y topologías. [Microsoft](https://learn.microsoft.com/en-us/ssms/components-features) · [Oracle](https://docs.oracle.com/en/database/oracle/sql-developer/24.3/rptug/sql-developer-concepts-usage.html) |
| Flyway | El Markdown reúne SQL y evidencia del ensayo aislado con un comando reproducible desde el IDE. | Falta ampliar la promoción por ambiente, los controles de cambios y las pruebas de integración continua con roles restringidos. [Comprobaciones de Flyway](https://documentation.red-gate.com/flyway/reference/commands/check) |
| MongoDB Compass y Redis Insight | Esta entrega concentra Primeros pasos en SQLite, MySQL y PostgreSQL. | Siguen pendientes la edición documental revisada y las agregaciones visuales en MongoDB, así como la gestión de claves y la verificación amplia de permisos en Redis. [Compass](https://www.mongodb.com/docs/compass/) · [Redis Insight](https://redis.io/insight/) |

## 0.19.198 y candidato de administración

Cada puntuación cubre cinco recorridos definidos para AdisDB. Las pruebas se ejecutaron en AdisDB con datos desechables. La documentación de los fabricantes sirve como referencia funcional. Sigue pendiente repetir los ensayos en sus aplicaciones.

| Referente | Puntos | Evidencia de AdisDB |
|---|---:|---|
| DBeaver Ultimate | **10/10** | Pares explícitos y mapeos, comparación de resultados cargados, escritura selectiva en ambos sentidos entre MySQL y PostgreSQL y tarea reutilizable en SQL Server Developer con una cuenta de escritura limitada. La prueba de SQL Server usa dos esquemas de la misma base. [Comparación de datos](https://dbeaver.com/docs/dbeaver/Data-compare/) |
| SQL Server Management Studio | **10/10** | Consulta, DDL revisado, restauración lógica, dos planes de Query Store con un lector sin acceso a la tabla y control de trabajos existentes de Agent con `SQLAgentOperatorRole`. La gestión probada incluye historial, habilitación, deshabilitación, inicio y detención. [SQL Server Agent](https://learn.microsoft.com/en-us/ssms/agent/sql-server-agent) |
| Oracle SQL Developer | **10/10** | Conexión y catálogo de PDB, depuración PL/SQL paso a paso con lectura de variable, respaldo lógico, control de PDB y planes, y Data Pump con exportación, remapeo, importación y comprobación de integridad. Se verificó en Oracle Free 23.26.4 con el JAR empaquetado de 0.19.198. [Oracle SQL Developer](https://docs.oracle.com/en/database/oracle/sql-developer/24.3/rptug/sql-developer-concepts-usage.html) |
| MySQL Workbench | **10/10** | Consulta y exploración, diseño estructural con reordenamiento aplicado, migración revisada de una tabla H2 → MySQL, diagnóstico por consulta con Performance Schema y respaldo/restauración SQL. La conversión comprobó un valor decimal con su escala, el valor predeterminado y texto Unicode. [Asistente de migración](https://dev.mysql.com/doc/workbench/en/wb-migration.html) · [Métricas de consultas](https://dev.mysql.com/doc/refman/8.4/en/performance-schema-statement-summary-tables.html) |
| pgAdmin 4 | **10/10** | Consulta, catálogo, DDL y restauración con evidencia previa. PostgreSQL 16.9 validó el monitor con `pg_monitor` sin acceso a datos, concesión y revocación de roles, RLS de lectura, publicación de tabla y `VACUUM ANALYZE`. [Políticas de seguridad por fila](https://www.pgadmin.org/docs/pgadmin4/latest/rls_policy_dialog.html) |

[Matriz de pruebas de esta entrega](TEST_MATRIX.md#candidato-de-administración-y-transferencia) · [Madurez global y criterios pendientes](../ADISDB_EXCELLENCE_SCORECARD.md)

## 0.19.197 · Navicat Premium y DBeaver Ultimate

| Referente | AdisDB | Evidencia de esta entrega | Brecha principal |
|---|---:|---|---|
| Navicat Premium | **10/10** | La programación recurrente y la reanudación entre MySQL y PostgreSQL completan el recorrido de transferencias programadas. La prueba conserva los lotes confirmados y aplica únicamente los datos pendientes o nuevos. | Ampliar la matriz de rutas de transferencia, la conversión de rutinas y la restauración programada por edición de servidor. |
| DBeaver Ultimate | **9/10** | Pares de tablas 2, mapeo de columnas y clave 2, comparación desde resultados cargados 2, escritura selectiva multimotor 2, cobertura de tareas multimotor 1. | Probar las tareas reutilizables en más destinos y ampliar la escritura revisada a otros motores. |

La evaluación usa cinco recorridos por referente. La madurez global ponderada conserva **7,19/10**. [Pruebas del candidato](TEST_MATRIX.md#019197--resultados-cargados-y-transferencia-recurrente) · [Automatización de Navicat](https://www.navicat.com/en/products/automation?product=navicat-premium) · [Comparación de datos en DBeaver](https://dbeaver.com/docs/dbeaver/Data-compare/)

## 0.19.196 · Navicat Premium

| Recorrido | Puntos | Evidencia |
|---|---:|---|
| Copia relacionada en un mismo motor | 2/2 | Claves foráneas y reanudación en los ensayos nativos de transferencia relacionada. |
| Revisión y sincronización selectiva | 2/2 | La CLI revisa, aprueba y sincroniza las filas elegidas de MySQL y MariaDB. |
| Conversión entre motores | 2/2 | El recorrido definido cubre UUID y sus valores predeterminados, JSON, texto sin límite y enteros sin signo con valores máximos. |
| Transferencia recurrente | 1/2 | Hay tareas reutilizables. Quedan por verificar recurrencia, reintentos y reanudación conjunta entre servidores de motores distintos. |
| Restauración programada por motor | 2/2 | MySQL y MariaDB, más la restauración repetida desde un respaldo verificado hacia otra base en PostgreSQL y SQL Server LocalDB. |

**Resultado de los cinco recorridos · 9/10**, frente a 7/10 en la evaluación anterior. La conversión de rutinas, los tipos dependientes del proveedor y la repetición de restauraciones con dependencias cíclicas en SQL Server quedan fuera del recorrido probado. La nota ponderada del IDE se mantiene en **7,19/10**. [Pruebas del candidato](TEST_MATRIX.md#019196--conversiones-y-restauración-programada) · [Transferencia de datos en Navicat Premium](https://www.navicat.com/en/products/data-transfer?product=navicat-premium) · [Matriz de Navicat Premium](https://www.navicat.com/en/products/navicat-premium-feature-matrix)

## 0.19.195 · dbForge Studio for MySQL

| Recorrido | Puntos | Evidencia |
|---|---:|---|
| Comparación por clave | 2/2 | Mapeo explícito de columnas y recuento de ausencias, filas adicionales y modificaciones. |
| Sincronización selectiva | 2/2 | Escritura de la selección aprobada con comprobación del destino bajo bloqueo. |
| Informe por columna | 2/2 | Informe HTML de la comparación y recuentos por columna. |
| Automatización por CLI | 2/2 | Vista previa, aprobación y escritura en procesos independientes con auditoría y códigos de salida. |
| Respaldo y restauración automatizados | 2/2 | El programador verificó recurrencia, retención, restauración en otra base, integridad y el informe del destino con roles restringidos en MySQL 8.4.13 y MariaDB 10.4.32 y 12.3.3. |

**Resultado de los cinco recorridos · 10/10.** Los puntos provienen de pruebas de AdisDB. La comparación directa de cada producto con los mismos datos y hardware sigue pendiente. [Pruebas de respaldo](TEST_MATRIX.md#019195--respaldo-y-restauración-programados) · [Respaldo por CLI de dbForge](https://docs.devart.com/studio-for-mysql/backup-and-restore-of-mysql-databases/backup-arguments-cmd.html)

## 0.19.194 · dbForge Studio for MySQL

| Recorrido | Puntos | Evidencia |
|---|---:|---|
| Comparación por clave | 2/2 | La receta mapea las columnas y registra ausencias, filas adicionales y modificaciones. |
| Sincronización selectiva | 2/2 | El comando aplica la selección aprobada y comprueba los valores bajo bloqueo. |
| Informe por columna | 2/2 | HTML de la comparación y recuentos por columna. |
| Automatización por CLI | 2/2 | Procesos independientes verificaron comparación, selección, aprobación, salida estructurada y auditoría en MySQL y MariaDB. |
| Respaldo y restauración automatizados | 1/2 | Queda repetir la restauración programada en servidores con distintos roles y versiones. |

**Resultado del alcance documentado · 9/10.** El punto nuevo corresponde al flujo de comparación y sincronización reproducido en AdisDB. La comparación directa bajo las mismas condiciones con dbForge queda pendiente. [Matriz de pruebas](TEST_MATRIX.md#019194--comparación-y-sincronización-por-cli) · [CLI de dbForge](https://docs.devart.com/studio-for-mysql/comparing-and-synchronizing-data-in-databases/comparing-data-through-cmd.html)

## 0.19.192 · Oracle SQL Developer

La evaluación conserva los cinco recorridos de Oracle de la 0.19.191. La administración de PDB y los planes estimados suman **2/2** dentro de Oracle Free 23.26.4. Con una cuenta restringida se verificaron los operadores, el catálogo y la ausencia de ejecución de la consulta. Desde la raíz se verificaron cierre, apertura en lectura, apertura en escritura, protección de la semilla y rechazo de una aprobación obsoleta.

| Recorrido | Puntos verificados | Alcance |
|---|---:|---|
| Conexión y lectura de catálogo en PDB | 2/2 | Catálogo con cuenta de PDB. |
| Exploración y análisis PL/SQL | 1/2 | Lectura de paquetes y firmas. La interacción del depurador requiere completar su ensayo nativo. |
| Respaldo lógico y restauración | 2/2 | Respaldo SQL de AdisDB validado previamente. |
| Administración de PDB y planes | 2/2 | Apertura y cierre revisados. Plan estimado con predicados y esquema explícito. |
| Data Pump desde el IDE | 0/2 | Interfaz y trabajo Oracle implementados. Falta confirmar exportación, importación y conservación de filas y restricciones sobre el candidato. |

**Puntuación verificada actual · 7/10.** Este resultado usa la edición Oracle Free y los roles definidos en el laboratorio. [Comparación histórica](#019191--comparación-por-recorridos) · [Oracle SQL Developer](https://docs.oracle.com/en/database/oracle/sql-developer/24.3/rptug/sql-developer-concepts-usage.html)

## 0.19.191 · Comparación por recorridos

Cada fila puntúa **cinco recorridos de AdisDB** frente al referente. Cada recorrido vale 2 puntos si el escenario descrito tiene evidencia reproducible, 1 si la cobertura es parcial y 0 si falta evidencia suficiente. El alcance varía según la especialidad del producto. Las referencias de los fabricantes fijan el alcance. Las notas se basan en ensayos de AdisDB, incluida evidencia de entregas anteriores que se indica en cada fila. Una comparación directa con el mismo servidor, hardware y conjunto de datos sigue pendiente.

| Referente | AdisDB | Desglose de los cinco recorridos | Brecha principal y referencia |
|---|---:|---|---|
| DataGrip | **10/10** | Inspecciones por ámbito 2, tipos y firmas 2, navegación y usos 2, renombrado revisado 2, comparación estructural selectiva 2. [Rúbrica original](#019186--recorridos-frente-a-datagrip) · [Pruebas 0.19.191](TEST_MATRIX.md#019191--firmas-por-dialecto) | Ampliar refactorización de sobrecargas, referencias de catálogo y DDL nativo fuera del escenario actual. [JetBrains](https://www.jetbrains.com/help/datagrip/project-analysis.html) |
| SQLyog Ultimate | **10/10** | Consulta y exploración 2, copia relacionada 2, comparación estructural 2, sincronización recurrente 2, respaldo y restauración programados 2. Se conserva la nota acotada de MySQL/MariaDB. [Pruebas 0.19.185](TEST_MATRIX.md#019185--paridad-mysql-y-mariadb) | Ampliar los lotes a claves compuestas o de texto y repetir los escenarios frente a SJA. [Webyog](https://sqlyogkb.webyog.com/article/157-starting-database-synchronization) |
| dbForge Studio for MySQL | **8/10** | Comparación por clave 2, sincronización selectiva revisada 2, informe por columna 2, automatización por CLI 1, respaldo y restauración automatizados 1. [Sincronización](TEST_MATRIX.md#019187--alcance-de-la-sincronización) · [Informes](TEST_MATRIX.md#en-desarrollo--informes-de-tablas-y-consultas-comparadas) · [CLI](TEST_MATRIX.md#019175--tareas-guardadas-en-la-cli-y-empaquetado-debian) | Unificar en el mismo flujo de CLI comparación, sincronización, códigos de error e informe auditable. [Devart](https://docs.devart.com/studio-for-mysql/comparing-and-synchronizing-data-in-databases/comparing-data-through-cmd.html) |
| DBeaver Ultimate | **7/10** | Pares explícitos de tablas 2, mapeo de columnas y clave 2, comparación desde resultados 1, escritura selectiva multimotor 1, ejecución de tareas en distintos motores 1. [Informes de tablas y consultas](TEST_MATRIX.md#en-desarrollo--informes-de-tablas-y-consultas-comparadas) | Reutilizar las filas ya cargadas sin volver a ejecutar el SELECT y extender la escritura selectiva a más motores. [DBeaver](https://dbeaver.com/docs/dbeaver/Data-compare/) |
| Navicat Premium | **7/10** | Copia relacionada en un mismo motor 2, revisión y sincronización selectiva 2, mapeo entre motores 1, transferencia recurrente 1, restauración automatizada por motor 1. [Pruebas de transferencia](TEST_MATRIX.md#en-desarrollo--reanudación-en-oracle-y-sql-server) · [Sincronización](TEST_MATRIX.md#019187--alcance-de-la-sincronización) · [CLI](TEST_MATRIX.md#019175--tareas-guardadas-en-la-cli-y-empaquetado-debian) | Completar mapeos de tipos, valores predeterminados y rutinas. Repetir las restauraciones programadas en servidores de distintos motores. [Navicat](https://www.navicat.com/en/products/navicat-premium-feature-matrix) |
| MySQL Workbench | **7/10** | Consulta y exploración MySQL 2, diseño visual con edición estructural 1, conversión de esquema y datos a MySQL 1, diagnóstico de rendimiento 1, respaldo y restauración SQL 2. [Exploración y respaldo](TEST_MATRIX.md#019185--paridad-mysql-y-mariadb) · [Relaciones](TEST_MATRIX.md#019171--relaciones-entre-bases-y-navegación-por-teclado) | Revisar las conversiones objeto por objeto y ampliar los informes de rendimiento del motor. [Oracle MySQL](https://www.mysql.com/products/workbench/migrate/) |
| SQL Server Management Studio | **7/10** | Consultas y selección de base 2, cambios estructurales con previsualización 2, respaldo lógico y restauración 2, Query Store 1, SQL Server Agent 0. [Barra de consulta](TEST_MATRIX.md#019180--barra-de-consulta-por-motor) · [Relaciones](TEST_MATRIX.md#en-desarrollo--creación-y-eliminación-revisadas-de-claves-foráneas-en-sql-server) · [Query Store](TEST_MATRIX.md#019170--query-store-y-planes-históricos-de-sql-server) · [Respaldos](../ADISDB_EXCELLENCE_SCORECARD.md#resultado-por-dimensión) | Verificar Query Store con roles limitados en SQL Server Developer e implementar el recorrido de Agent. [Microsoft](https://learn.microsoft.com/en-us/ssms/agent/sql-server-agent) |
| pgAdmin 4 | **7/10** | Consulta y catálogo 2, comparación estructural y DDL 2, respaldo lógico y restauración 2, monitor de actividad 1, roles, RLS, publicaciones y mantenimiento 0. [Comparación](TEST_MATRIX.md#019191--firmas-por-dialecto) · [Restauración](TEST_MATRIX.md#019172--ensayo-de-restauración-local) · [Monitor](TEST_MATRIX.md#019176--revisión-sql-y-bloqueos-de-postgresql) | Completar operaciones nativas de administración y comprobar los permisos del operador. [pgAdmin](https://www.pgadmin.org/docs/pgadmin4/latest/index.html) |
| Oracle SQL Developer | **5/10** | Conexión y lectura de catálogo en PDB 2, exploración y análisis de paquetes PL/SQL 1, respaldo lógico y restauración 2, administración de PDB y planes 0, Data Pump desde el IDE 0. [Firmas PL/SQL](TEST_MATRIX.md#019191--firmas-por-dialecto) · [Respaldos](../ADISDB_EXCELLENCE_SCORECARD.md#resultado-por-dimensión) | Validar planes y administrar PDB y Data Pump con permisos limitados. La depuración de PL/SQL sigue abierta. [Oracle](https://docs.oracle.com/en/database/oracle/sql-developer/24.3/rptug/sql-developer-concepts-usage.html) |

El **10/10 frente a DataGrip** cubre la resolución de firmas que faltaba en el corte anterior. PostgreSQL, SQL Server, MySQL, MariaDB y Oracle completaron los escenarios de inferencia definidos para cada dialecto. Los tipos complejos, el SQL dinámico y la resolución de símbolos entre proyectos conservan sus condiciones pendientes. La [madurez global ponderada](../ADISDB_EXCELLENCE_SCORECARD.md) es **7,12/10**.

## 0.19.190 · Estado comparativo

La madurez ponderada de AdisDB sigue en **7,12/10**. La entrega compacta la interfaz de macOS al 80 % y mantiene las pruebas de zoom explícito. Los resultados de **10/10 frente a SQLyog Ultimate** y **9/10 frente a DataGrip** corresponden a cinco recorridos delimitados de las versiones 0.19.185 y 0.19.186. Las comparaciones restantes indican brechas por flujo con documentación de los fabricantes.

- **Editor y catálogo.** Frente a DataGrip, ampliar tipos y firmas en SQL Server, MySQL y Oracle. Frente a MySQL Workbench, hacer revisable la conversión de objetos y tipos por separado. [Autocompletado de DataGrip](https://www.jetbrains.com/help/datagrip/auto-completing-code.html) · [Asistente de MySQL Workbench](https://dev.mysql.com/doc/workbench/en/wb-migration.html)
- **Transferencias y comparación.** Frente a Navicat, DBeaver y dbForge, priorizar mapeos de tipos entre motores, escritura selectiva y fallos reproducibles por CLI. Verificar la recuperación tras interrupción en cada motor. [Navicat Premium](https://www.navicat.com/en/products/navicat-premium-feature-matrix) · [Comparación de datos en DBeaver](https://dbeaver.com/docs/dbeaver/Data-compare/) · [CLI de dbForge](https://docs.devart.com/studio-for-mysql/comparing-and-synchronizing-data-in-databases/comparing-data-through-cmd.html)
- **Administración nativa.** SQL Server Management Studio, Oracle SQL Developer y pgAdmin siguen como referencias para Agent, Data Pump, roles de PostgreSQL y mantenimiento. La evidencia de AdisDB es reproducible para los escenarios detallados en la matriz.

[Evaluación ponderada](../ADISDB_EXCELLENCE_SCORECARD.md) · [Pruebas del candidato](TEST_MATRIX.md#019190--zoom-del-80--en-macos)

## 0.19.187 · Recorridos de referencia para la revisión

Consulta documental del 7 de diciembre de 2026. Las versiones fijan la referencia de cada recorrido. La evidencia competitiva de esta sección es documental. Los resultados y notas de AdisDB proceden de sus propios ensayos. La comparación directa queda pendiente de ejecutar ambos productos con el mismo servidor, datos, hardware, rol y escenario de fallo.

| Referente y versión | Recorrido documentado | Resultado en AdisDB y contraste pendiente |
|---|---|---|
| SQLyog Ultimate 13.3.1 | Configurar la sincronización con SJA, comparar objetos y ejecutar un respaldo programado. [Versión](https://sqlyogkb.webyog.com/article/203-version-history-2025) · [Sincronización](https://sqlyogkb.webyog.com/article/157-starting-database-synchronization) | 0.19.185 obtuvo **10/10** en los cinco recorridos acotados con MySQL/MariaDB. El candidato 0.19.187 añade el rechazo de una revisión obsoleta. Falta ejecutar el mismo conflicto de claves, recuperación y restauración en SQLyog con la misma cuenta. |
| DataGrip 2026.3 | Resolver tipos y firmas, saltar a una definición, revisar un renombrado y comparar esquemas. [Análisis de proyecto](https://www.jetbrains.com/help/datagrip/project-analysis.html) · [Comparación y migración](https://www.jetbrains.com/help/datagrip/schema-comparison-and-migration.html) | 0.19.186 obtuvo **9/10** en los cinco recorridos documentados. PostgreSQL tuvo evidencia de inferencia y migración. Queda ejecutar sobre los mismos archivos y catálogos las sobrecargas ambiguas y la comparación de DDL en los demás dialectos. |
| Navicat Premium 17 para Windows | Comparar diferencias, elegir filas y repetir la sincronización con una tarea guardada. [Manual de sincronización y automatización](https://www.navicat.com.cn/manual/pdf_manual/en/navicat_17/win_manual/navicat_en.pdf#page=283) | AdisDB tiene revisión manual y tareas de sincronización MySQL/MariaDB. Falta cotejar selección, mapeos de tipos, reintentos y permisos en una ruta entre motores con el mismo conjunto de tablas. |
| DBeaver Ultimate 26.3 | Comparar dos tablas o resultados de consulta y revisar las diferencias. La edición documenta comparar resultados visibles sin volver a ejecutar las consultas. [Notas de la versión](https://dbeaver.com/dbeaver-ultimate-release-notes/) · [Comparación de datos](https://dbeaver.com/docs/dbeaver/Data-compare/) | AdisDB compara tablas y resultados de consultas con mapeo explícito e informa la cobertura. Queda ensayar el recorrido con los mismos resultados, motor, claves y límites de lectura, además de ampliar su cobertura de escritura multimotor. |
| dbForge Studio for MySQL Enterprise 2026.2.109 | Ejecutar una comparación automatizada y exportar el SQL de sincronización y el informe. [Ediciones](https://www.devart.com/dbforge/mysql/studio/editions.html) · [Versión](https://www.devart.com/dbforge/mysql/studio/revision_history.html) · [CLI](https://docs.devart.com/studio-for-mysql/comparing-and-synchronizing-data-in-databases/comparing-data-through-cmd.html) | AdisDB tiene informes por columna, CLI de comparación y sincronización aprobada desde tareas. Queda cotejar un mismo flujo selectivo con reporte, fallo por deriva y estado de salida reproducible. |
| SQL Server Management Studio 22.12.1 | Consultar planes históricos en Query Store y revisar una tarea de SQL Server Agent. [Versión](https://learn.microsoft.com/en-us/ssms/release-notes-ssms) · [Query Store](https://learn.microsoft.com/en-us/sql/relational-databases/performance/monitoring-performance-by-using-the-query-store) · [Agent](https://learn.microsoft.com/en-us/sql/ssms/agent/sql-server-agent) | AdisDB comprobó Query Store y dos planes en LocalDB. Queda ejecutar el mismo recorrido en SQL Server Developer con Agent y roles limitados, incluido un cambio de usuario durante la revisión. |
| Oracle SQL Developer de escritorio 24.3 | Inspeccionar una PDB y un plan y ensayar exportación y restauración con las herramientas DBA. [Guía de la versión](https://docs.oracle.com/en/database/oracle/sql-developer/24.3/rptug/sql-developer-concepts-usage.html) | AdisDB tiene lecturas de catálogo y evidencia de reanudación y respaldo lógico en Oracle Free. PDB, planes y Data Pump siguen abiertos en el [criterio DBA](CRITERIOS_PENDIENTES.md#b-editor-conexiones-y-administración). |
| pgAdmin 4 de escritorio 9.19 | Crear y revisar un rol, administrar una publicación y ejecutar mantenimiento con un usuario restringido. [Roles](https://www.pgadmin.org/docs/pgadmin4/9.19/role_dialog.html) · [Publicaciones](https://www.pgadmin.org/docs/pgadmin4/9.19/publication_dialog.html) · [Mantenimiento](https://www.pgadmin.org/docs/pgadmin4/9.19/maintenance_dialog.html) | AdisDB verificó catálogo, roles efectivos en recorridos concretos y monitor de PostgreSQL. Queda reproducir administración de roles, RLS, publicaciones y mantenimiento con el mismo esquema y los mismos permisos. |

## 0.19.186 · Recorridos frente a DataGrip

**9/10 en la rúbrica de cinco recorridos**, con hasta dos puntos por recorrido. La evaluación usa las funciones documentadas por JetBrains y pruebas de AdisDB. [Análisis de proyecto](https://www.jetbrains.com/help/datagrip/project-analysis.html) · [Usos](https://www.jetbrains.com/help/datagrip/find-highlight-usages.html) · [Refactorización](https://www.jetbrains.com/help/datagrip/refactoring-source-code.html) · [Comparación y migración](https://www.jetbrains.com/help/datagrip/schema-comparison-and-migration.html)

| Recorrido | Puntos | Evidencia y alcance |
|---|---:|---|
| Inspecciones de nombres por ámbito | 2 | Alias, CTE y columnas de subconsultas con inspecciones comprobadas en PostgreSQL y MariaDB. |
| Autocompletado, tipos y firmas por dialecto | 1 | PostgreSQL resuelve tipos numéricos, retornos anidados, sobrecargas, argumentos variádicos y conversiones implícitas acotadas. La misma profundidad queda abierta en SQL Server, MySQL y Oracle. |
| Índice, usos y navegación | 2 | Desde una consulta del proyecto, F12 abre la columna declarada en otro archivo. El índice separa nombres iguales de esquemas diferentes y los alias de consultas anidadas. Los usos se limitan a referencias estáticas que el índice reconoce. |
| Renombrado con vista previa | 2 | El renombrado de columnas y rutinas comprueba el ámbito, las referencias y los archivos. La prueba invalida un plan cuando aparece un archivo SQL nuevo. Los símbolos dinámicos y las sobrecargas requieren revisión manual. |
| Comparación y migración de estructura | 2 | PostgreSQL comprobó una comparación de columnas con selección individual y ejecutó el borrador en un esquema de prueba. MySQL/MariaDB conserva la comparación de columnas, índices y objetos programables. Queda ampliar el DDL nativo a más objetos y motores. |

[Pruebas de la entrega](TEST_MATRIX.md#019186--editor-y-comparación-estructural)

El diseñador de PostgreSQL comprueba la identidad de las tablas, columnas y claves antes de cambiar una relación, y muestra el rol que ejecutará el DDL. PostgreSQL 16.9 verificó el rechazo de aprobaciones antiguas y el flujo de creación y eliminación desde la ventana. [Matriz de pruebas](TEST_MATRIX.md#en-desarrollo--creación-y-eliminación-revisadas-de-claves-foráneas-en-postgresql)

El diseñador de SQL Server extiende la revisión a la creación y eliminación de claves foráneas. La ventana muestra la cuenta efectiva, el destino y el SQL. LocalDB en Windows y SQL Server Developer en Debian verificaron que una aprobación queda invalidada si se recrea una tabla o una clave durante la revisión. Quedan los recorridos equivalentes en más motores y macOS. [Matriz de pruebas](TEST_MATRIX.md#en-desarrollo--creación-y-eliminación-revisadas-de-claves-foráneas-en-sql-server)

Los pares arbitrarios y los resultados de consultas comparten el informe HTML con la CLI y el programador. El informe indica qué lado quedó incompleto y conserva el número de celdas modificadas por columna. PostgreSQL y H2 verificaron el flujo en escenarios de comparación. Quedan más combinaciones de motores, ordenamientos y roles en tareas programadas. [Matriz de pruebas](TEST_MATRIX.md#en-desarrollo--informes-de-tablas-y-consultas-comparadas)

La creación de bases desde el Explorador muestra el SQL, el servidor y la cuenta efectiva antes de pedir el nombre exacto. Los ensayos pasaron en PostgreSQL, MySQL, MariaDB y SQL Server Developer. Sigue pendiente verificar Snowflake y extender la revisión a las demás rutas administrativas. [Matriz de pruebas](TEST_MATRIX.md#en-desarrollo--creación-de-bases-desde-el-explorador)

La reanudación de transferencias relacionadas verificó 50.002 filas en Oracle Free y SQL Server Developer con una cuenta de permisos restringidos. Ambos ensayos comprobaron claves compuestas y cambios de otra sesión. En Oracle se automatizó también la comprobación del bloqueo y la conservación de las filas confirmadas al reintentar. [Matriz de pruebas](TEST_MATRIX.md#en-desarrollo--reanudación-en-oracle-y-sql-server)

AdisDB 0.19.181 presenta las consultas y las herramientas en la misma fila. El ensayo alternó documentos con resultados y opciones distintos y verificó el cierre individual. [Matriz de pruebas](TEST_MATRIX.md#019181--pestañas-sql-independientes)

AdisDB 0.19.180 identifica el motor activo en la barra de consulta y adapta el selector a bases, esquemas o archivos. Los ensayos comprobaron el destino de la consulta con MySQL, MariaDB, PostgreSQL, SQL Server LocalDB, H2 y SQLite. [Matriz de pruebas](TEST_MATRIX.md#019180--barra-de-consulta-por-motor)

AdisDB 0.19.179 usa una sola barra de contexto para Consulta SQL y conserva las opciones de lectura por documento. A escala alta agrupa los controles secundarios en menús y deja disponibles las acciones de conexión. Quedan validaciones con operadores y pruebas de escritorio en más entornos. [Matriz de pruebas](TEST_MATRIX.md#019179--barra-de-contexto-de-consulta-sql)

AdisDB 0.19.178 amplía la búsqueda de datos con selección filtrada, progreso, cancelación y apertura por teclado. PostgreSQL verificó la cancelación con un bloqueo real y el control de rol. MCP permite revisar un artefacto local y verificar su aprobación. Siguen abiertas las pruebas de búsqueda en otros motores y la introspección MCP con roles. [Matriz de pruebas](TEST_MATRIX.md#019178--búsqueda-de-datos-y-revisión-de-migraciones)

AdisDB 0.19.177 muestra el plan nativo de MongoDB y, al medir la consulta, presenta los documentos y las claves examinados. Pasó el recorrido con el controlador oficial y un rol de lectura. La cobertura de MongoDB aún requiere más versiones, topologías y operaciones de escritura con revisión. [Matriz de pruebas](TEST_MATRIX.md#019177--consultas-y-planes-nativos-de-mongodb)

AdisDB 0.19.176 añade la revisión local del SQL del asistente y el monitor de esperas de PostgreSQL. La interfaz presenta los PID y el evento bajo el rol activo. Quedan el seguimiento histórico de las esperas, diagnósticos equivalentes por motor y las evaluaciones por modelo y dialecto con un proveedor real. [Matriz de pruebas](TEST_MATRIX.md#019176--revisión-sql-y-bloqueos-de-postgresql)

AdisDB 0.19.175 ejecuta tareas guardadas y revisadas desde la CLI. En SQLite pasaron una transferencia de tablas relacionadas y una restauración. La matriz de automatización todavía requiere esos recorridos en otros motores y promoción en staging. [Matriz de pruebas](TEST_MATRIX.md#019175--tareas-guardadas-en-la-cli-y-empaquetado-debian)

AdisDB 0.19.173 compara dos planes de Query Store y presenta la actividad histórica por plan. SQL Server LocalDB verificó el cambio de acceso al índice sin volver a ejecutar la consulta. Quedan SQL Server de servidor, Agent, la validación gráfica de otros sistemas y el diagnóstico de regresiones de más motores. [Matriz de pruebas](TEST_MATRIX.md#019173--comparación-de-planes-y-respaldo-a-ensayo)

AdisDB 0.19.172 ensaya la restauración de respaldos portátiles PostgreSQL desde la interfaz y la CLI, con una instancia temporal propia en Windows. La validación cubre integridad del archivo y conteo de filas. Frente a Navicat y dbForge quedan la repetición programada, la restauración con aprobación de destino y la recuperación a un instante. [Matriz de pruebas](TEST_MATRIX.md#019172--ensayo-de-restauración-local)

AdisDB 0.19.171 amplía el diseñador ER para relaciones entre bases MySQL y MariaDB. MariaDB 10.4.32 verificó el alcance, el cambio de destino y la cascada. El plan visual ofrece navegación por teclado. Quedan la matriz gráfica multiplataforma y la comparación de planes históricos. [Matriz de pruebas](TEST_MATRIX.md#019171--relaciones-entre-bases-y-navegación-por-teclado)

AdisDB 0.19.165 conserva la comparación visible al cancelar en Database DevOps. El reintento lee el catálogo de nuevo y el cierre de la pestaña libera únicamente el trabajo auxiliar. [Matriz de pruebas](TEST_MATRIX.md#019165--cancelación-y-actualización-de-database-devops)

AdisDB 0.19.164 conserva el selector de cambios, la revisión de tres vías y las acciones en ventanas compactas de DevOps. En Windows se verificaron 2.000 diferencias con escala al 200 %. Quedan las pruebas de este flujo en Linux y macOS y la medición con catálogos reales de mayor tamaño. [Matriz de pruebas](TEST_MATRIX.md#019164--database-devops-en-ventanas-compactas)

AdisDB 0.19.163 reconoce las firmas de funciones SQL Server por base y esquema y presenta alias de tipo y funciones con retorno de tabla. El alcance se verificó en LocalDB. Quedan más reglas de inferencia y la navegación a estas funciones desde el editor. [Matriz de pruebas](TEST_MATRIX.md#019163--firmas-de-funciones-sql-server)

AdisDB 0.19.162 reconoce tipos y sobrecargas de PostgreSQL para columnas del catálogo, conversiones explícitas y literales numéricos. El editor deja a la vista las candidatas cuando falta información para identificar una firma exacta. Quedan la inferencia en expresiones complejas y firmas equivalentes para más dialectos. [Matriz de pruebas](TEST_MATRIX.md#019162--firmas-de-funciones-postgresql)

AdisDB 0.19.161 completa la edición de relaciones PostgreSQL entre esquemas desde el diagrama. El selector ya distingue identificadores entre comillas. Se verificaron la aplicación de la restricción, la revisión del SQL y los controles a 200 %. Siguen pendientes los recorridos gráficos de Linux y macOS y la edición estructural en más motores. [Matriz de pruebas](TEST_MATRIX.md#019161--relaciones-postgresql-entre-esquemas)

AdisDB 0.19.160 permite sustituir una clave foránea de SQL Server sin abandonar el diagrama. La prueba de LocalDB cambió el esquema de destino y conservó la definición ante rechazos. Quedan los ensayos en servidor, los recorridos gráficos de Linux y macOS y más operaciones estructurales del modelador. [Matriz de pruebas](TEST_MATRIX.md#019160--edición-visual-de-relaciones-de-sql-server)

AdisDB 0.19.159 distingue los esquemas de SQL Server en el Explorador, el diagrama y el constructor visual. Los borradores conservan la base elegida y el lienzo abre el destino exacto de una clave foránea. Quedan el reemplazo visual de claves de SQL Server, la validación gráfica nativa en Linux y macOS y pruebas con permisos restringidos. [Matriz de pruebas](TEST_MATRIX.md#019159--esquemas-de-sql-server-en-herramientas-visuales)

AdisDB 0.19.158 añade navegación por claves foráneas desde el lienzo y sus menús de teclado. PostgreSQL conserva el catálogo y el esquema al abrir la estructura referenciada y devuelve un aviso de tabla ocupada ante un bloqueo de edición. Quedan la navegación con esquemas explícitos en SQL Server, la edición de relaciones entre esquemas y la validación gráfica nativa en Linux y macOS. [Matriz de pruebas](TEST_MATRIX.md#019158--navegación-por-relaciones-en-diagramas-er)

AdisDB 0.19.157 permite revisar y aplicar desde el diagrama una modificación de clave foránea PostgreSQL. Se verificó que cancelar conserva la relación, que un rechazo del motor revierte el cambio y que la aprobación caduca al cambiar de contexto. Quedan la edición de relaciones entre esquemas, la cobertura de otros motores y la validación gráfica nativa en Linux y macOS. [Matriz de pruebas](TEST_MATRIX.md#019157--edición-visual-de-claves-foráneas-postgresql)

AdisDB 0.19.156 exporta diagramas completos y zonas visibles en segundo plano. La prueba con 5.000 tablas mantuvo la interfaz atendiendo eventos y verificó la protección del archivo anterior en caso de fallo. Quedan la edición estructural avanzada y la validación gráfica en Linux y macOS. [Matriz de pruebas](TEST_MATRIX.md#019156--exportación-er-en-segundo-plano)

AdisDB 0.19.155 conserva la correspondencia de las claves compuestas de PostgreSQL y distribuye diagramas grandes sin reducir las tarjetas. Quedan la edición estructural reversible, las pruebas de comprensión y la validación gráfica en Linux y macOS. [Matriz de pruebas](TEST_MATRIX.md#019155--distribución-de-diagramas-y-catálogo-postgresql)

AdisDB 0.19.154 permite deshacer y rehacer movimiento, tamaño y color de las tarjetas del diagrama y ofrece acciones de columna por teclado. Quedan una prueba de comprensión con usuarios, la cobertura gráfica nativa de otros sistemas y más operaciones de edición sobre modelos extensos. [Matriz de pruebas](TEST_MATRIX.md#019154--edición-visual-de-diagramas)

AdisDB 0.19.153 permite ensayar desde la CLI la restauración de respaldos portátiles H2 y SQLite y conserva los disparadores de SQLite. Frente a los flujos de respaldo de Navicat y dbForge, quedan la repetición programada de los ensayos, la restauración automatizada con aprobación de destino, las pruebas en distintas versiones de servidor y la recuperación a un instante. [Matriz de pruebas](TEST_MATRIX.md#019153--disparadores-sqlite-y-ensayos-de-restauración)

AdisDB 0.19.151 conserva la distribución al abrir diagramas ER extensos y permite localizar una tabla desde la lista y exportar la zona visible. Quedan las pruebas de edición, comprensión y rendimiento con diagramas complejos en más sistemas. [Matriz de pruebas](TEST_MATRIX.md#019151--diagramas-er-extensos)

AdisDB 0.19.150 mantiene el menú principal y las acciones del editor visibles en ventanas compactas y deja espacio para los resultados al aumentar el escalado. El recorrido se verificó en Windows. Quedan la comprobación gráfica en Linux y macOS y las pruebas de modelado complejo. [Matriz de pruebas](TEST_MATRIX.md#019150--consultas-en-ventanas-compactas)

El diseño de AdisDB 0.19.149 incorpora superficies diferenciadas, controles adaptables y la opción de cambiar la apariencia del editor SQL de forma independiente. La separación entre apariencia del editor y de la aplicación toma como referencia el flujo de personalización de Visual Studio 2026. [Referencia de diseño](https://devblogs.microsoft.com/visualstudio/a-first-look-at-the-all%E2%80%91new-ux-in-visual-studio-2026/)

En 0.19.148, la creación de respaldos y la verificación SHA-256 ya se pueden automatizar desde la CLI. Se usa el mismo formato de respaldo que el programador. Frente a SQLyog, Navicat y dbForge quedan la restauración automatizada con aprobación del destino, la recuperación a un instante y la sincronización con reglas de conflicto. [Matriz de pruebas](TEST_MATRIX.md#019148--respaldo-y-verificación-por-cli)

## Comparación por flujo · AdisDB 0.19.147

La puntuación ponderada de AdisDB mide el alcance verificado en su propio repositorio. Las capacidades de los otros productos se consultaron en su documentación oficial. La comparación de rendimiento entre productos sigue pendiente.

| Producto | Qué ofrece en el mismo flujo | Qué le falta a AdisDB |
|---|---|---|
| DataGrip | Análisis de archivos y fuentes de datos, navegación por referencias y comparación de esquemas. | La 0.19.186 aporta referencias de columnas y rutinas, renombrado revisado entre archivos y comparación selectiva de columnas PostgreSQL. Quedan tipos y firmas con la misma profundidad en más dialectos, navegación a más objetos de catálogo y comparación ampliada de DDL. [Evaluación por recorrido](#019186--recorridos-frente-a-datagrip) |
| DBeaver Enterprise / Ultimate | Compara pares de tablas y resultados de consulta, genera SQL de sincronización y permite automatizar tareas. | AdisDB compara pares con mapeos y recetas reutilizables. Falta generar un plan de sincronización selectiva desde ese mismo comparador y validarlo contra un resultado parcial, deriva y permisos. [Comparación de datos](https://dbeaver.com/docs/dbeaver/Data-compare/) · [Gestión de tareas](https://dbeaver.com/docs/dbeaver/Task-Management/) |
| Navicat Premium | Transferencia entre motores con opciones de mapeo, perfiles y automatización. | AdisDB copia familias de tablas, conserva claves compuestas y reanuda por lotes. La CLI de tareas verificó transferencias y restauración revisada en SQLite. Quedan la matriz de restauración programada por motor y los mapeos de tipos, valores predeterminados, restricciones y rutinas. [Transferencia](https://www.navicat.com/en/products/data-transfer?product=navicat-premium) |
| SQLyog Ultimate | Sincronización en ambos sentidos con prioridad del origen, configuración reutilizable, respaldos mediante SJA y comparación de esquemas MySQL/MariaDB. | **10/10 en los cinco recorridos evaluados.** Consulta y exploración 2, copia relacionada 2, comparación estructural 2, sincronización recurrente 2, respaldo y restauración mediante tareas 2. En MySQL 8.4 y MariaDB 10.4 pasaron la sincronización por lotes de 20.573 filas, la resolución de conflictos, la aprobación después de un lote fallido, la comparación de vistas, disparadores y eventos y el reemplazo revisado de rutinas. Los lotes requieren claves primarias numéricas de InnoDB. La comparación tiene cobertura acotada por tipo de objeto y el reemplazo guiado cubre rutinas compatibles. [Opciones de sincronización](https://sqlyogkb.webyog.com/article/158-synchronization-option) · [Comparación de esquemas](https://sqlyogkb.webyog.com/article/164-schema-synchronization) · [Pruebas nativas](TEST_MATRIX.md#019185--paridad-mysql-y-mariadb) |
| dbForge Studio for MySQL | Comparación de datos mediante CLI, informes y scripts de sincronización. | AdisDB incluye informes y CLI de comparación y promoción. Falta unificar comparación, sincronización y auditoría reproducible por columna y fila. [Comparación por CLI](https://docs.devart.com/studio-for-mysql/comparing-and-synchronizing-data-in-databases/comparing-data-through-cmd.html) |
| MySQL Workbench | Asistente para migrar a MySQL con revisión del esquema convertido y copia de datos. | AdisDB permite destinos de varios motores y revisa las dependencias. Quedan la revisión objeto por objeto de conversiones, el manejo guiado de incompatibilidades y más pruebas con varias versiones de MySQL. [Migration Wizard](https://dev.mysql.com/doc/workbench/en/wb-migration.html) |

La [comparativa 0.19.134](COMPARATIVA_IDES_0.19.134.md) revisa cinco flujos para cada uno de siete IDE y cita la documentación oficial. El mapa histórico de 17 referencias, incluidas las herramientas especializadas por motor, sigue disponible en la [comparativa 0.19.132](COMPARATIVA_IDES_0.19.132.md). La [evaluación ponderada](../ADISDB_EXCELLENCE_SCORECARD.md) registra por separado la madurez interna de AdisDB.

## Comparación de datos en el candidato 0.19.134

| Flujo de referencia | Avance comprobado | Brecha abierta |
|---|---|---|
| Informe de datos de dbForge | Informe HTML con resumen por tabla, límite de lectura y cobertura parcial. | Informes por columna y ejecución por CLI. [Documentación de dbForge](https://docs.devart.com/studio-for-mysql/comparing-and-synchronizing-data-in-databases/datacompare-arguments.html) |
| Comparación de DBeaver Enterprise | Mapeo de columnas y clave. El SQL de sincronización queda limitado a tablas comparadas completamente. | Comparación de tablas arbitrarias, resultados SQL y tareas de comparación reutilizables fuera de las recetas de migración. [Documentación de DBeaver](https://dbeaver.com/docs/dbeaver/Data-compare/) |

## Cambios de paridad hasta el candidato 0.19.144

| Área | Alcance actual de AdisDB | Siguiente brecha comprobable |
|---|---|---|
| Protección de escrituras | El mantenimiento, la cuadrícula y el editor revisan el destino. La copia de tablas vuelve a comprobar la definición y exige el nombre calificado antes de reemplazar. PostgreSQL 16.9 conservó el destino al fallar el intercambio por bloqueo o por una vista dependiente. Las tareas con escritura se pausan si el ejecutor se interrumpe y conservan el avance registrado. | Ampliar las pruebas de reemplazo a otros servidores, permisos limitados y pérdida de sesión. TablePlus documenta la revisión del SQL pendiente de la cuadrícula antes de confirmar o descartar. [TablePlus Safe Mode](https://tableplus.com/docs/gui-tools/code-review-and-safemode) |
| Editor SQL | Inspecciones por ámbito con alias, columnas ambiguas y referencias correlacionadas verificadas en PostgreSQL y MariaDB. | El proyecto navega entre archivos por tablas, vistas, columnas y rutinas estáticas. PostgreSQL amplía las firmas con coerciones numéricas. Quedan más dialectos y referencias de catálogo, sobrecargas en archivos y SQL dinámico. [DataGrip Project Analysis](https://www.jetbrains.com/help/datagrip/project-analysis.html) |
| Transferencias | Migración de tablas relacionadas con comparación por clave y reanudación programada de PostgreSQL a MySQL y MariaDB. SQLite y SQL Server LocalDB recuperaron una copia interrumpida con clave foránea compuesta. Las búsquedas agrupadas en PostgreSQL bajaron de 14 004 a 284 en un ensayo de 7 002 filas. | El comparador de pares explícitos de tablas y resultados SELECT se usa desde receta, programador y CLI. Quedan la sincronización desde estas comparaciones, mayores volúmenes y la verificación de Oracle en Docker. [DBeaver Enterprise y Ultimate Data Compare](https://dbeaver.com/docs/dbeaver/Data-compare/) |
| Recuperación y distribución | Cinco combinaciones de escritorio y cinco laboratorios nativos aprobados en CI sobre 0.19.138. Oracle y SQL Server restauraron un respaldo lógico. GitHub publicó los archivos verificados de escritorio. | Probar instalación con una cuenta restringida, ampliar los casos de restauración y cerrar la autenticidad del canal en la etapa de firmas. [Estado de implementación](../IMPLEMENTATION_STATUS.md) |

La comparación recoge capacidades descritas en la documentación de cada producto y evidencia reproducible de AdisDB. Una comparación de rendimiento requiere el mismo servidor, datos y hardware.

**Corte histórico:** AdisDB 0.19.118 · 3 de diciembre de 2026. La referencia a AdisDB 0.19.99 queda conservada como historial y no debe usarse para decidir si una capacidad ya está implementada.

### Avance local de 0.19.124 y criterios abiertos

| Área | Evidencia propia | Criterio pendiente |
|---|---|---|
| Database DevOps | Artefactos revisables, aprobaciones ligadas a los archivos, perfiles de destino, sandbox H2/SQLite probado | Ejecutar las pruebas de los cinco proveedores Docker y cubrir permisos de lectura, DML y DDL por versión |
| Distribución | Cinco paquetes de prueba con arquitectura, tamaño, SHA-256 y selección del actualizador verificados | Autenticidad del manifiesto con autoridad independiente y pruebas nativas de instalación y actualización |
| Productividad SQL | Explorador por motor, edición de resultados y menús de tablas y bases | Autocompletado semántico por dialecto y catálogos grandes con tiempos medidos |
| Transferencia y recuperación | Copia de tablas con staging, importación y comparación de estructura | Paridad de índices, triggers, rutinas y permisos, reanudación verificable y restauración ensayada |
| Automatización e inteligencia | Tareas de aplicación y extensión inicial de diagnósticos | CLI estable, MCP con permisos, CI/CD por ambientes y análisis de impacto reproducible |

El [estado de implementación](../IMPLEMENTATION_STATUS.md) registra las pruebas de esta entrega. La tabla histórica siguiente conserva el corte 0.19.118.

| Capacidad | AdisDB 0.19.118 | DBeaver | DataGrip | Navicat/dbForge | Estado de AdisDB |
|---|---|---|---|---|---|
| Conectores relacionales | MySQL/MariaDB, SQL Server, PostgreSQL, Oracle, SQLite, H2 | Amplios | Amplios | Amplios | PARTIAL; adaptadores por motor en consolidación |
| MongoDB/Redis | Explorador nativo con lectura MQL inicial | Extensiones/conectores | Conectores según edición | Soporte según producto | PARTIAL; Mongo CRUD, Explain y edición documental pendientes |
| Editor SQL | Editor, resultados, edición y autocompletado existente | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | PARTIAL; falta AST semántico por dialecto |
| Comparación de esquemas | Base/repositorio y tres vías inicial | Disponible según producto | Disponible | Disponible | PARTIAL; falta resolución completa y drift |
| Migraciones | `up.sql`, `down.sql`, `verify.sql`, metadatos | Disponible mediante herramientas | Disponible | Disponible | PARTIAL; falta sandbox real y aprobaciones |
| Diagramas ER | Diseño reversible, navegación a tablas referenciadas, exportación en segundo plano y edición de claves de PostgreSQL y SQL Server LocalDB | Disponible | Disponible | Disponible | Parcial. Quedan la edición estructural por motor, la virtualización y los ensayos gráficos en Linux y macOS. |
| Administración de servidores | Paneles específicos iniciales | Amplia según conector | Integraciones | Amplia según edición | PARTIAL |
| IA de bases de datos | Vicky y proveedores configurables | Varía por edición | Asistente integrado | Varía por producto | EVOLUCIÓN; debe incluir evidencias y permisos |
| CLI/MCP | Contratos en diseño | No comparable directamente | No comparable directamente | No comparable directamente | MISSING como producto estable |
| CI/CD | Plantillas y validaciones iniciales | Integraciones externas | Integraciones externas | Integraciones externas | PARTIAL; falta despliegue controlado |
| Protección de producción | Confirmaciones ligadas al destino en el Explorador, el editor y la cuadrícula. Auditoría local y bloqueo de sesión en la promoción CLI | Depende de configuración | Depende de configuración | Depende de configuración | PARTIAL. Objetos almacenados con pruebas específicas. Quedan rutas de administración y tareas |

## Conclusión

AdisDB ya tiene una base diferenciadora en la combinación de catálogo normalizado, revisión Database DevOps, asistente y distribución multiplataforma. La brecha principal frente a IDE maduros no es la cantidad de pantallas, sino la verificación real por motor, la profundidad de los adaptadores, el sandbox de migraciones, el análisis semántico SQL y la operación reproducible.

## Auditoría reproducida en 0.19.118

| Flujo | Implementación actual | Evidencia de esta sesión | Resultado | Limitación profesional |
|---|---|---|---|---|
| Conectar, catálogo y consulta | Catálogo normalizado, lectura asíncrona, cancelación y resultados protegidos | `build.ps1`; pruebas de catálogo y cancelación de la suite | PASSED | Faltan matrices por versión, edición y privilegios reales |
| Database DevOps | Base/repositorio/tres vías, artefactos revisables, aprobación y destino explícito | `DatabaseDevOpsPanelTest`, `ThreeWaySchemaDiffTest`, `ThreeWayReviewPanelTest` | PASSED | Docker y servidores reales bloqueados en este entorno |
| Sandbox | H2 y SQLite locales; Compose generado automáticamente para cinco motores | `MigrationSandboxServiceTest`, `SandboxProvidersTest` | PARCIAL/BLOCKED | El IDE no puede sustituir el daemon Docker del sistema |
| Transferencia | Traducción de tipos/defaults, staging y reanudación por clave | `TableCopyStagingTest`, `TransferCompatibilityPolicyTest` | PASSED | Índices, triggers, rutinas, permisos y checkpoints multimotor pendientes |
| Distribución | Versión 0.19.118, ZIP y manifiesto con SHA-256 verificados | `tools/verify-release-artifacts.ps1` | PASSED | Firma pública y downgrade protection pendientes |
| IA / automatización | Cliente IA con contrato local; CLI/MCP aún no producto estable | `AiClientTest` (loopback permitido) | PARCIAL/BLOCKED | Requiere consentimiento, token privado, Tailscale y revisión humana |

Las etiquetas `DBeaver`, `DataGrip` y `Navicat/dbForge` de la tabla superior son referencias funcionales acotadas, no afirmaciones de rendimiento ni de paridad completa; no se ejecutó una comparación externa en esta sesión.

## Tres siguientes entregas

1. **P0 — Laboratorio real multimotor.** Criterio: PostgreSQL, MySQL/MariaDB, SQL Server y Oracle ejecutan `up.sql`, rechazan un `verify.sql` fallido, invalidan una aprobación modificada y limpian contenedor/volumen con roles de lectura, DML y DDL documentados.
2. **Distribución.** Verificar rechazo de downgrade e instalación con cuenta restringida. Dejar firma del manifiesto y cadena de confianza de escritorio y Android para la última etapa.
3. **P1 — Automatización gobernada.** Criterio: CLI/MCP expone introspección y prevalidación usando los mismos servicios, exige destino/aprobación/permisos y deja auditoría sin secretos antes de ejecutar cualquier SQL.
