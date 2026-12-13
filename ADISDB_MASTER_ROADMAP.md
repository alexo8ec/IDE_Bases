# AdisDB — hoja maestra de ejecución

**En desarrollo después de 0.19.214.** SQL Server reconoce referencias de base, esquema y función en el renombrado revisado y comprueba las dependencias de las bases consumidoras identificadas antes del retiro. Quedan más recorridos de SQL dinámico, validación con otros contextos de catálogo y refactorización en los dialectos restantes. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--renombrado-entre-bases-de-sql-server)

**En desarrollo después de 0.19.214.** SQL Server incorpora los tipos espaciales y jerárquicos a la ayuda de firmas, con métodos de columnas y funciones entre bases. Quedan las propiedades de instancia, las expresiones con origen derivado y los recorridos de renombrado entre bases y en otros dialectos. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--tipos-espaciales-y-jerárquicos-de-sql-server)

**En desarrollo después de 0.19.214.** PostgreSQL incorpora firmas polimórficas y resuelve arreglos mixtos, enumeraciones, rangos y multirangos. El renombrado por firma verifica las llamadas anidadas calificadas de `pg_catalog`. Queda ampliar las conversiones, la resolución entre candidatas y las clases de rutinas verificadas en los demás dialectos. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--firmas-polimórficas-en-postgresql)

**En desarrollo después de 0.19.214.** SQLite comprueba la escritura y la identidad del archivo al revisar migraciones programadas. Windows y Debian verificaron que la sustitución en la misma ruta invalida la aprobación y separa los registros de avance. Queda ampliar la prueba a macOS y a los recorridos gráficos pendientes. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--identidad-y-escritura-en-migraciones-de-sqlite)

**En desarrollo después de 0.19.214.** Las recetas programadas de H2 comprueban permisos y ruta del archivo antes de crear tablas, añadir filas o abrir el registro de avance. Quedan los permisos heredados que H2 TCP oculta y los recorridos de escritorio y programador en las plataformas pendientes. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--permisos-en-migraciones-programadas-de-h2)

**En desarrollo después de 0.19.214.** La copia interactiva de tablas relacionadas en Oracle Free verifica permisos y cuota para crear y limpiar tablas, y permisos de lectura, inserción y relaciones al usar tablas existentes. Queda verificar el recorrido gráfico y extender la comprobación a las demás rutas y ediciones. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--permisos-en-la-copia-interactiva-de-oracle)

**En desarrollo después de 0.19.214.** La creación programada en un esquema ajeno de Oracle verifica permisos, cuota y capacidad de limpieza. Queda repetir la validación en otras ediciones y otros sistemas de escritorio. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--creación-programada-en-un-esquema-ajeno-de-oracle)

**En desarrollo después de 0.19.214.** La copia relacionada de Oracle descubre referencias a claves únicas y conserva el orden de columnas y el momento inicial de comprobación. La matriz pendiente incluye los destinos heterogéneos y otras ediciones. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--relaciones-a-claves-únicas-en-oracle)

**En desarrollo después de 0.19.214.** Oracle comprueba los permisos antes de la transferencia por lotes, la comparación y la creación programada. Quedan la cobertura de los motores embebidos, los recorridos gráficos por plataforma y las otras ediciones de Oracle. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--permisos-en-migraciones-programadas-de-oracle)

**En desarrollo después de 0.19.214.** La creación programada en MySQL y MariaDB comprueba los permisos efectivos del destino antes de crear tablas e índices o instalar relaciones. Queda ampliar la comprobación a Oracle y los demás destinos y repetir los recorridos por plataforma. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--creación-programada-y-permisos-de-mysql-y-mariadb)

**En desarrollo después de 0.19.214.** Se amplía a MySQL y MariaDB la comprobación de permisos en comparación y reanudación programadas. MariaDB además comprueba si la cuenta puede leer la información necesaria para verificar las claves foráneas. Queda comprobar permisos efectivos para crear tablas en MySQL y MariaDB, y ampliar la matriz en Oracle y los demás destinos. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--permisos-directos-en-migraciones-de-mysql-y-mariadb)

**En desarrollo después de 0.19.214.** SQL Server verifica los permisos de lectura, inserción, identidad y creación de tablas antes de iniciar una migración programada. Se añade cobertura a la revisión previa de PostgreSQL. Quedan la extensión a los demás destinos y las rutas por plataforma. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--permisos-directos-en-migraciones-de-sql-server)

**En desarrollo después de 0.19.214.** PostgreSQL verifica permisos efectivos de esquema y columnas antes de las escrituras programadas. La revisión persistente registra la invalidación y muestra el permiso faltante en la interfaz y la CLI. Quedan los ensayos de permisos directos en los demás motores y la verificación de las rutas restantes por plataforma. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--permisos-directos-en-migraciones-programadas)

**En desarrollo después de 0.19.214.** Las migraciones programadas vuelven a verificar identidad y estructura al llegar al punto de escritura. Un cambio invalida la aprobación y queda registrado. Para completar el criterio quedan los ensayos de cambios de permisos directos y las rutas de escritorio, CLI y programador en todos los motores anunciados. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--identidad-en-migraciones-programadas)

**En desarrollo después de 0.19.214.** SQL Server sigue las columnas de escritura de CTE a través de tablas derivadas anidadas y distingue colisiones con proyecciones calculadas. Los recorridos pendientes del editor abarcan más formas de expresión, fuentes de forma variable y la validación en otros motores y plataformas. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--tablas-derivadas-en-cte-de-escritura-de-sql-server)

**En desarrollo después de 0.19.214.** SQL Server completa columnas sin calificador en CTE con fuentes físicas y distingue la ambigüedad de la falta de metadatos. Los próximos recorridos del editor abarcan proyecciones derivadas, más tipos de expresiones y verificación en los motores y plataformas restantes. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--resolución-de-columnas-sin-alias-en-cte-de-sql-server)

**En desarrollo después de 0.19.214.** SQL Server distingue los destinos de una CTE con `JOIN` y conserva el origen al completar una escritura. Los próximos ensayos del editor cubren proyecciones sin calificador, más expresiones y recorridos del catálogo y permisos en los motores y plataformas restantes. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--cte-de-escritura-con-join-en-sql-server)

**En desarrollo después de 0.19.214.** SQL Server incorpora destinos de escritura en CTE de tabla única con columnas renombradas y comprobación de permisos. Los siguientes recorridos del editor incluyen proyecciones con varias fuentes y permisos de catálogo en los motores y plataformas restantes. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--cte-como-destino-en-sql-server)

**En desarrollo después de 0.19.214.** El editor añade evidencia para alias de `UPDATE`, CTE en inserciones y asignaciones agrupadas. Queda ampliar las escrituras cuyo destino es una CTE, el análisis de expresiones y los recorridos de catálogo en los demás motores y sistemas de escritorio. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--escrituras-con-alias-y-cte-en-el-editor)

**En desarrollo después de 0.19.214.** MySQL y MariaDB se suman a PostgreSQL y SQL Server con sugerencias según permisos y tablas temporales de la sesión. Queda ampliar el catálogo verificado a otros motores, las escrituras con alias y CTE y la validación gráfica en Linux y macOS. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--autocompletado-e-inspección-de-catálogo-en-mysql-y-mariadb)

**En desarrollo después de 0.19.214.** SQL Server se suma a PostgreSQL con autocompletado e inspección según el contexto de la sesión y los permisos del motor. Quedan recorridos de catálogo en otros motores, formas de escritura con alias y CTE y validación gráfica en Linux y macOS. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--autocompletado-e-inspección-de-catálogo-en-sql-server)

**En desarrollo después de 0.19.214.** PostgreSQL verifica el orden de resolución, las tablas temporales y los permisos de lectura y escritura en el autocompletado. Continúa la ampliación de los recorridos del editor a otros motores, formas de escritura y análisis de tipos. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--autocompletado-de-catálogo-en-postgresql)

**En desarrollo después de 0.19.214.** La inspección SQL comprueba destinos y cantidades de valores en sentencias de escritura y el contexto efectivo del catálogo en PostgreSQL. El siguiente cierre requiere extender las comprobaciones de catálogo a otros motores y ampliar los casos de escrituras con CTE, fuentes de `UPDATE` y proyecciones complejas. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--inspección-de-escrituras-y-contexto-postgresql)

**En desarrollo después de 0.19.214.** SQL Server completa el recorrido de despliegue en dos etapas para funciones con permisos directos compatibles. Oracle amplía la revisión de referencias dinámicas. El siguiente cierre del editor requiere ampliar el análisis de expresiones y firmas en los dialectos restantes. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--despliegue-del-renombrado-de-funciones)

**En desarrollo después de 0.19.214.** SQL Server verifica la identidad de una función antes de cambiar los archivos del proyecto. SQL Server y PostgreSQL amplían el análisis de SQL dinámico en ese flujo. Para cerrar el criterio quedan el despliegue del cambio de nombre en SQL Server y la cobertura de otros dialectos y referencias. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--renombrado-de-funciones-sql-server-y-sql-dinámico)

**En desarrollo después de 0.19.214.** PostgreSQL amplía el renombrado por firma a expresiones condicionales y arreglos. SQL Server amplía la identidad de tipos a XML con colección de esquemas. El cierre del criterio requiere extender el renombrado por firma a otros motores y ampliar la cobertura de SQL dinámico. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--refactorización-postgresql-y-xml-de-sql-server)

**En desarrollo después de 0.19.214.** El editor resuelve los tipos de `CASE` y `COALESCE` en las sobrecargas verificadas con PostgreSQL 16.9. El siguiente cierre del criterio requiere extender las pruebas de tipos y del renombrado por firma a otros motores. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--firmas-de-postgresql-con-expresiones-condicionales)

**En desarrollo después de 0.19.214.** La regresión de la carga inicial de H2 pasa en Windows y Linux. La preparación detecta archivos Android conservados incompletos o alterados antes de promover escritorio. Queda verificar la próxima revisión empaquetada en la matriz alojada y comparar los manifiestos públicos tras la sincronización. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--autocompletado-inicial-y-entrega)

**Candidato 0.19.214.** Redis incorpora edición revisada de valores de texto. La siguiente validación del explorador requiere otras versiones, topologías y la ejecución gráfica del candidato en los equipos restantes. [Pruebas](docs/TEST_MATRIX.md#019214--edición-revisada-de-redis)

**0.19.213 · Editor validado en los tres sistemas.** La navegación de incidencias pasa a **2/2** y la madurez global a **8,10/10**. El siguiente cierre del editor requiere resolver sobrecargas y tipos complejos en más dialectos y verificar el renombrado entre archivos y catálogos. La auditoría de la publicación estable conserva las huellas y la revisión de los binarios. [Rúbrica](ADISDB_EXCELLENCE_SCORECARD.md) · [Pruebas](docs/TEST_MATRIX.md#019213--navegación-a-incidencias-en-escritorio)

**0.19.211 · Ensayo alojado en staging.** GitHub Actions verificó revisión, bloqueo por cambios, aplicación y auditoría en PostgreSQL desechable con TLS. Automatización, CLI y MCP alcanza **10/10** y la nota ponderada sube a **7,98/10**. Queda probar `apply` contra una base de staging separada del runner. [Pruebas](docs/TEST_MATRIX.md#019211--ensayo-alojado-en-staging) · [Criterios](docs/CRITERIOS_PENDIENTES.md)

**En desarrollo sobre 0.19.211.** El laboratorio compara columnas, claves, índices JDBC y definiciones de vistas antes y después de la compensación. El siguiente cierre de DevOps requiere vincular la aprobación al estado estructural del destino y comprobarlo antes de ejecutar DDL. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--verificación-del-rollback) · [Criterios](docs/CRITERIOS_PENDIENTES.md)

**En desarrollo sobre 0.19.211.** La inspección SQL identifica el catálogo sin verificar, los límites de análisis y las sentencias fuera de alcance. Queda ampliar el análisis por dialecto y la cobertura gráfica de Linux y macOS. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--cobertura-de-la-inspección-sql)

**En desarrollo sobre 0.19.211.** Las inspecciones simultáneas quedan aisladas por consulta. MySQL y MariaDB amplían la evidencia de navegación a la sentencia cuando el servidor devuelve un error sin posición. Sigue pendiente la matriz gráfica de Linux y macOS. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--inspecciones-simultáneas)

**En desarrollo sobre 0.19.211.** La inspección SQL queda integrada en la pestaña de consulta y valida el texto antes de navegar. El escenario de Windows verifica archivos con Unicode, cambio de pestaña y edición durante el análisis. Queda repetir el recorrido en Linux, macOS y con más motores. [Evidencia](docs/TEST_MATRIX.md#en-desarrollo--navegación-a-incidencias-sql)

**En desarrollo sobre 0.19.210.** La lectura de metadatos deja de analizar SQL. La línea base reproducible pasa a **2/2** con PostgreSQL, MySQL y MariaDB y lleva Rendimiento y estabilidad a **10/10** y la nota global a **7,80/10**. [Mediciones](docs/PERFORMANCE_BENCHMARKS.md#línea-base-de-catálogo-y-transferencia)

**Ensayo anterior sobre 0.19.210.** Las inserciones de varias filas estabilizaron la copia por lotes de MySQL y MariaDB bajo latencia. Concurrencia y estrés pasó a **2/2** tras un ensayo combinado en tres motores con cancelación, pérdida de conexión y consultas simultáneas. Este cambio llevó la nota global a **7,70/10**. [Mediciones](docs/PERFORMANCE_BENCHMARKS.md#transferencias-por-lotes-con-latencia)

**En desarrollo sobre 0.19.210.** La cancelación detiene una escritura JDBC bloqueada en la copia relacionada. PostgreSQL confirmó que conserva el avance por lotes y permite reintentar sin duplicados. También se protege el destino si el usuario abrió una transacción con `BEGIN`. [Evidencia](docs/TEST_MATRIX.md#en-desarrollo--cancelación-de-transferencias-bloqueadas)

**En desarrollo sobre 0.19.210.** Paginación y exportación pasan a **2/2** tras verificar resultados grandes, memoria acotada y cancelación en los siete motores con paginación nativa. Este cambio llevó la madurez global a **7,60/10**. [Mediciones](docs/PERFORMANCE_BENCHMARKS.md#paginación-y-exportación-de-resultados-grandes)

**En desarrollo sobre 0.19.210.** SQL Server registra la fecha de instalación de migraciones con `DATETIME2(3)` y resuelve el historial con las mismas reglas de esquema que usa para escribirlo. La promoción aprobada y su reversión pasaron con un usuario limitado en LocalDB. Queda repetir la promoción CLI con TLS en SQL Server Developer y en staging externo. [Evidencia](docs/TEST_MATRIX.md#en-desarrollo--historial-de-migraciones-en-sql-server)

**En desarrollo sobre 0.19.210.** El renombrado de PostgreSQL ya identifica la firma a partir de columnas calificadas. El análisis de PL/pgSQL detiene ediciones cuando encuentra SQL dinámico que requiere revisión. El siguiente tramo del editor es soportar más expresiones y repetir navegación y refactorización por firma en otros motores. [Evidencia](docs/TEST_MATRIX.md#en-desarrollo--renombrado-validado-con-columnas-postgresql)

**Aceptación sobre 0.19.207.** Pasó la actualización con paquetes completos en macOS Intel y Apple Silicon en CI. La promoción por TLS se verificó con roles limitados en PostgreSQL, MySQL y MariaDB. Siguen pendientes el escenario de staging externo, la edición licenciada de Oracle y las pruebas de calidad de IA que quedaron para revisión. [Aceptación pendiente](docs/CRITERIOS_PENDIENTES.md)

**En desarrollo sobre 0.19.207.** MCP local alcanza 2/2 tras verificar introspección PostgreSQL con alcance explícito y dos clientes. La nota ponderada sube a 7,50/10. La siguiente brecha local prioritaria sigue siendo la resolución y refactorización de símbolos SQL en más motores. [Brecha hasta 10](docs/CRITERIOS_PENDIENTES.md#cuánto-falta-para-1010)

**0.19.207.** SQL Server conserva los tipos definidos por el usuario en columnas y resultados de funciones al resolver firmas. Se entrega el renombrado por firma de PostgreSQL y la resolución de colecciones de Oracle. Los siguientes criterios de editor son el renombrado entre archivos y catálogos en más motores y la detección de referencias dinámicas. [Pruebas](docs/TEST_MATRIX.md#019207--firmas-sql-y-distribución)

**En desarrollo sobre 0.19.206.** Proyecto SQL prepara el renombrado de una sobrecarga de PostgreSQL y revalida la firma antes de editar archivos. Oracle amplía el análisis a colecciones SQL con nombre. La siguiente etapa de editor extiende la navegación por firma a otros dialectos y cubre argumentos inferidos con mayor profundidad. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--renombrado-por-firma-y-colecciones-de-oracle)

**0.19.206.** La ayuda de firmas cubre campos compuestos y dominios de PostgreSQL con permisos por columna. Sigue pendiente la navegación y el renombrado por firma entre archivos y catálogos, así como ampliar la resolución de tipos complejos a otros dialectos. [Pruebas](docs/TEST_MATRIX.md#019206--tipos-compuestos-de-postgresql)

**0.19.205.** La recuperación por lotes cubre cuatro puntos de fallo y comprueba las relaciones, las restricciones y la repetición. MySQL y MariaDB agrupan búsquedas por clave en transferencias elegibles. PostgreSQL distingue elementos y cortes de arreglo al resolver la firma. Las siguientes mejoras de editor son tipos compuestos y refactorización por firma. [Pruebas](docs/TEST_MATRIX.md#019205--recuperación-de-50002-filas)

**0.19.204.** En macOS, la restauración del espacio de trabajo elige el monitor con mayor área de intersección y usa el principal si la ventana quedó fuera de todos. Intel y Apple Silicon aprobaron la ventana principal al 80 % y la revisión de IA al 200 % con el Java de los paquetes. El siguiente paso de distribución es verificar la instalación y la actualización gráfica entre versiones completas con cuentas estándar. Firma pública y notarización quedan aplazadas. [Pruebas](docs/TEST_MATRIX.md#019204--ventana-y-paquetes-de-escritorio)

**0.19.203.** El editor usa la proyección de salida para ordenar operaciones de conjunto. La entrega prepara el instalador y los paquetes de cinco combinaciones de sistema y arquitectura, con un inventario verificado contra el manifiesto y los SHA-256. Quedan los ensayos gráficos nativos y la firma pública de macOS. [Pruebas](docs/TEST_MATRIX.md#019203--editor-sql-y-actualización-de-escritorio)

**En desarrollo.** El inspector resuelve columnas usadas como argumentos simples de funciones según el dialecto. La reanudación con 50.002 filas verifica el cierre antes y después del quinto commit en H2 y SQLite y la pérdida de confirmación por red en PostgreSQL. La promoción MySQL con TLS informa y audita el resultado parcial. Quedan estas pruebas de volumen en más servidores y los ensayos de staging en MariaDB y SQL Server. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--argumentos-sql-y-recuperación-con-50002-filas)

**En desarrollo.** Oracle Free y SQL Server Developer pasan el corte TCP al confirmar con un usuario de escritura limitado y una sesión concurrente. H2 y SQLite verifican el cierre de proceso tras confirmar. Queda ampliar el estrés con más volúmenes y puntos de fallo. La etapa de IA incorpora un ensayo reproducible de SQL por dialecto y rechaza cargar borradores truncados o ambiguos. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--calidad-de-ia-y-recuperación-tras-un-corte)

**En desarrollo.** La etapa de editor verifica la identidad de arreglos de PostgreSQL y la precisión de conversiones explícitas. La etapa de transferencias añade la pérdida de confirmación por TCP y la escritura concurrente. En distribución, la siguiente ejecución de macOS probará las ventanas con el contenido de los ZIP del candidato. [Pruebas](docs/TEST_MATRIX.md#en-desarrollo--firmas-sql-red-y-macos)

**En desarrollo.** El proyecto SQL abre la estructura de tablas y vistas del catálogo desde F12 cuando falta la definición local. La primera verificación nativa con permisos restringidos cubre PostgreSQL. Se completó la recuperación tras el commit en PostgreSQL y dos versiones de MariaDB. En el editor siguen la resolución del ámbito de búsqueda, las firmas complejas y el renombrado por firma. En transferencias sigue la matriz de latencia y pérdida de sesión. [Estado](IMPLEMENTATION_STATUS.md#en-desarrollo--navegación-al-catálogo-desde-sql) · [Evidencia](docs/TEST_MATRIX.md#en-desarrollo--navegación-al-catálogo)

**Entrega 0.19.198.** Paquetes de escritorio y manifiestos preparados para Windows, Linux y macOS. Oracle Free completó Data Pump y depuración de PL/SQL sobre ese JAR. El candidato de desarrollo añade control de Agent, administración PostgreSQL, sincronización revisada en SQL Server y el informe de consultas de MySQL/MariaDB. [Estado](IMPLEMENTATION_STATUS.md#candidato-de-administración-y-transferencia) · [Evidencia](docs/TEST_MATRIX.md#candidato-de-administración-y-transferencia)

**Candidato 0.19.197.** Se verifica la reanudación de una transferencia programada entre MySQL y PostgreSQL y se amplía la comparación a resultados cargados y escritura selectiva PostgreSQL. La siguiente brecha en este recorrido es repetir la ejecución programada con más motores de destino. [Estado](IMPLEMENTATION_STATUS.md#019197--resultados-cargados-y-transferencias-recurrentes)

**Candidato 0.19.196.** La transferencia amplía los mapeos de UUID, JSON, texto sin límite y enteros sin signo. El programador usa el importador portátil por motor. Para completar el alcance frente a Navicat, quedan perfiles recurrentes de transferencia con reintentos verificados y más rutas de conversión por dialecto. [Estado de implementación](IMPLEMENTATION_STATUS.md#019196--conversión-entre-motores-y-restauración-programada)

**Candidato 0.19.195.** El respaldo y la restauración programados completan los recorridos frente a dbForge Studio for MySQL. Siguen abiertas la recuperación a un instante, la prueba nativa de Data Pump y la gestión de SQL Server Agent. [Paridad por producto](docs/PROFESSIONAL_PARITY_MATRIX.md#019195--dbforge-studio-for-mysql) · [Estado](IMPLEMENTATION_STATUS.md#019195--respaldo-y-restauración-programados)

**Candidato 0.19.192.** La siguiente evaluación de Oracle cubre la PDB, el plan estimado, Data Pump y la depuración PL/SQL con usuarios y objetos sintéticos. La publicación requiere que la matriz de escritorio vuelva a aprobar el comparador en ventana compacta. [Estado](IMPLEMENTATION_STATUS.md#019192--postgresql-oracle-y-publicación-de-escritorio)

**Candidato 0.19.191.** Cinco motores tienen evidencia nativa de firmas. Los cinco recorridos de DataGrip suman 10/10 dentro del alcance publicado. Continúa la etapa de productividad con navegación de archivos a objetos de catálogo, renombrado por identidad de sobrecarga y verificación del conjunto ampliado de DDL por motor. [Matriz competitiva](docs/PROFESSIONAL_PARITY_MATRIX.md#019191--comparación-por-recorridos) · [Criterios globales](docs/CRITERIOS_PENDIENTES.md#b-editor-conexiones-y-administración)

**Candidato 0.19.190.** La prueba de escritorio en Mac debe abrir la barra de consultas al 80 % con una configuración nueva en Intel y Apple Silicon. Mantener las pruebas de instalación y recuperación con cuentas estándar. La firma del editor y la notarización se verifican en el último hito, cuando estén disponibles las credenciales de firma. [Criterios pendientes](docs/CRITERIOS_PENDIENTES.md)

**Candidato 0.19.189.** macOS usa un zoom predeterminado del 85 % y la matriz incluye el recorrido de la barra de consultas con esa configuración. Para cerrar el alcance pendiente de escritorio, verificar en Intel y Apple Silicon que una instalación con cuenta estándar abre el candidato al 85 %, muestra la barra de consultas a 980 × 680 y conserva un zoom explícito al actualizar. [Matriz de pruebas](docs/TEST_MATRIX.md#019189--escala-y-paquetes-de-escritorio)

**Candidato local 0.19.187.** La sincronización selectiva MySQL/MariaDB comprueba el rol, la definición revisada y la activación de claves foráneas. MySQL, SQL Server Developer y Oracle Free pasaron el cierre después del commit y antes de actualizar el diario. El staging PostgreSQL con TLS verificó promoción por rol y la invalidez de un artefacto cambiado. La siguiente repetición de recuperación corresponde a PostgreSQL 16.9 y MariaDB 10.4.32, con un escritor restringido que conserve las 250 filas confirmadas, recupere las 352 pendientes, verifique las 301 relaciones e inserte cero filas al repetir. [Condiciones por criterio](docs/CRITERIOS_PENDIENTES.md) · [Matriz de pruebas](docs/TEST_MATRIX.md)

**Candidato local 0.19.181.** Las consultas SQL comparten una fila de pestañas con las herramientas. Consulta SQL usa la barra superior, conserva las opciones de lectura por pestaña y presenta la base, esquema o archivo según el motor. [Matriz de pruebas](docs/TEST_MATRIX.md#019180--barra-de-consulta-por-motor)
**Fuente funcional detallada:** [ADISDB_PLATFORM_ROADMAP.md](ADISDB_PLATFORM_ROADMAP.md)  
**Estado verificable:** [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md)

**Auditoría más reciente:** [docs/AUDIT-0.19.118-2026-12-03.md](docs/AUDIT-0.19.118-2026-12-03.md). El build también puede salir de OneDrive mediante `build.ps1 -BuildRoot <ruta>` o `ADISDB_BUILD_DIR`; Docker sigue bloqueado cuando el runtime no está instalado.

Este documento conserva el orden de trabajo del proyecto. No convierte una maqueta, un mock o una prueba aislada en capacidad terminada.

## Prioridades de Project Excellence

| Etapa | Estado del corte | Entregable verificable |
|---|---|---|
| 0. Correcciones críticas | Verificado para 0.19.140 | Cinco combinaciones de escritorio y cinco motores en Docker aprobados. Oracle restauró un respaldo en un segundo contenedor y PostgreSQL completó el ensayo con su controlador fijado. |
| 1. Confiabilidad | Parcial | El Explorador, el editor y la cuadrícula vinculan la aprobación al destino. La promoción CLI conserva el bloqueo en la misma conexión física. Completar administración y tareas. La firma y la cadena de confianza de distribución quedan para la última etapa. |
| 2. Productividad | Parcial | Se verificaron firmas nativas en PostgreSQL, SQL Server, Oracle, MySQL y MariaDB. El proyecto SQL permite navegar y renombrar símbolos estáticos entre archivos. Quedan más referencias de catálogo, tipos complejos y renombrado de sobrecargas con pruebas por dialecto. [Matriz DataGrip](docs/PROFESSIONAL_PARITY_MATRIX.md#019191--comparación-por-recorridos) |
| 3. Profundidad multimotor | Parcial | El diseñador sustituye claves foráneas en LocalDB con revisión de catálogo, esquema, permisos y definición. PostgreSQL pasó la edición entre esquemas y la revisión del SQL generado. Queda repetir en SQL Server de servidor y ampliar adaptadores y administración por motor. |
| 4. Ingeniería de datos | Parcial | Oracle Free y SQL Server de servidor aprobaron la reanudación en 0.19.145. MySQL y SQL Server LocalDB pasaron el cierre abrupto en 0.19.147. Quedan repetir sobre el candidato actual con mayor volumen, latencia y roles restringidos. [Cierre 0.19.147](docs/CIERRE-ENTREGA-0.19.147.md) |
| 5. Database DevOps | Parcial | Ampliar drift, aprobaciones, verificación de estructura/datos y promoción con roles de staging. |
| 6. Automatización | Parcial | La CLI crea y verifica respaldos, ensaya restauraciones y ejecuta tareas revisadas. La transferencia y la restauración pasaron en SQLite. MCP local revisa migraciones y catálogos PostgreSQL con roles limitados. Quedan la matriz de tareas por motor y la promoción en staging. |

[Scorecard y progreso](ADISDB_EXCELLENCE_SCORECARD.md) · [Matriz de paridad actualizada](docs/PROFESSIONAL_PARITY_MATRIX.md)

## Paridad MySQL y MariaDB frente a SQLyog Ultimate

AdisDB 0.19.185 completó los cinco recorridos de la matriz con pruebas de sincronización recurrente en ambos sentidos, resolución de claves compartidas, tablas de más de 20.000 filas y comparación de objetos programables. La sincronización usa claves primarias numéricas de tablas InnoDB. Quedan por ampliar los tipos de clave, la cobertura de catálogos muy grandes y las reglas de resolución alternativas en otros flujos. [Matriz competitiva](docs/PROFESSIONAL_PARITY_MATRIX.md)

## Capacidades en desarrollo

### Fase 1 — Estabilización del núcleo

**Estado: PARTIAL.** El catálogo, las conexiones auxiliares, la cancelación, los límites de operaciones y la protección de resultados están implementados. La prueba PostgreSQL 16.9 cerró una conexión del laboratorio y confirmó que la recuperación conserva la base, el esquema y la otra sesión. La matriz de escritorio integra arranque del paquete, actualización y regresiones JDBC en Windows, Linux y macOS. GitHub Actions verificó Windows x64, Linux x64 y ARM64, y macOS x64 y ARM64 en 0.19.133. La instalación interactiva con permisos restringidos queda pendiente. [Matriz remota](https://github.com/alexo8ec/IDE_Bases/actions/runs/47457489505)

### Fase 2 — Database DevOps y migraciones

**Estado: PARTIAL.** Existen comparación base/repositorio, tres vías, artefactos `up.sql`/`down.sql`/`verify.sql`, sandbox H2/SQLite, proveedores Docker Compose para MySQL/MariaDB/PostgreSQL/SQL Server/Oracle, progreso, aprobación criptográficamente ligada al artefacto, bloqueo en el servicio de migraciones, una revisión final con selección de ambiente, perfiles persistentes sin secretos, elección de una conexión destino independiente, auditoría local y políticas diferenciadas por ambiente. Los cinco proveedores nativos aprobaron en 0.19.138. Quedan los escenarios de privilegios efectivos por motor y la promoción por ambiente.

### Fase 3 — Laboratorios multimotor

**Estado: VALIDADO en 0.19.138.** GitHub Actions aprobó los cinco proveedores Docker con destinos desechables. Oracle Free 23.5 recuperó la huella estructural tras revertir y restauró un respaldo en un segundo contenedor. PostgreSQL 16.4 completó el ensayo con su controlador fijado. SQLite y H2 usan destinos temporales locales y conservan las pruebas de integración. [Laboratorios y resultados](docs/REAL_ENGINE_LABS.md)

### Fase 4 — Núcleo multimotor y transferencias

**Estado: PARTIAL.** **Migrar tablas relacionadas** revisa tablas padre, dependientes y claves foráneas. Las tareas guardadas permiten mapear columnas, comparar por clave primaria y copiar filas faltantes hacia tablas existentes. Los laboratorios PostgreSQL ↔ MariaDB y PostgreSQL ↔ MySQL aprobaron la reanudación manual y programada con PostgreSQL de origen. La 0.19.140 comprobó 50 002 filas con escrituras concurrentes. La 0.19.141 comprobó las claves compuestas en SQLite y SQL Server LocalDB e incorpora el escenario de Oracle al laboratorio Docker. La 0.19.142 reduce las consultas de lectura por clave en PostgreSQL y H2 y confirma que el programador recupera la tarea después de un cierre abrupto en H2 y PostgreSQL. La matriz de 0.19.142 verificó SQL Server de servidor. La 0.19.143 incorpora el cambio de bloqueo para Oracle y el ensayo de cierre abrupto para MySQL y SQL Server. Oracle Free 23.26.4 y SQL Server 2022 CU15 Developer retomaron 50.002 filas con permisos limitados y concurrencia. Quedan los tipos propietarios, el estrés prolongado y ampliar la cobertura de pérdida de proceso.

### Fase 5 — Automatización

**Estado: PARTIAL.** La CLI de migraciones prevalida, comprueba aprobaciones y ejecuta en laboratorios aislados. GitHub Actions añade un control automatizado. La promoción vincula ambiente, destino, aprobación y credenciales externas. El laboratorio local con PostgreSQL y TLS comprobó promoción, verificación fallida, exclusión y pérdida de la sesión titular. MCP revisa artefactos locales y genera una instantánea del catálogo PostgreSQL limitada por rol y esquemas. Quedan los ensayos de staging externo con sus roles y los controles de repositorio para producción.

### Fase 6 — Inteligencia y gobierno

**Estado: PARTIAL/PENDING.** Hay integración con proveedores de IA e inspecciones de alias, CTE, columnas de catálogo y comparaciones numéricas evidentes. El editor en desarrollo añade navegación a la posición exacta y validación de columnas calificadas en proyecciones explícitas de CTE y subconsultas. El editor detecta columnas sin calificar ambiguas, reconoce referencias correlacionadas y propone alias del ámbito visible. Falta ampliar el análisis de expresiones y tipos, resolver funciones sobrecargadas y probar los casos nativos restantes. [Estado del editor](IMPLEMENTATION_STATUS.md#editor-sql--siguiente-entrega-en-desarrollo) Falta completar Impact Analyzer, Time Machine, Performance Advisor, Health Center, SQL Testing Studio y Data Pipeline Studio.

## Orden siguiente obligatorio

1. Repetir en la matriz del próximo candidato de distribución la reanudación con concurrencia, volumen y permisos limitados. El escenario local de 50.002 filas pasó en Oracle Free 23.26.4, SQL Server 2022 CU15 Developer y LocalDB. SQL Server Developer volvió a pasar con el JAR de la revisión del diseñador. [Prueba del candidato](docs/TEST_MATRIX.md#en-desarrollo--creación-y-eliminación-revisadas-de-claves-foráneas-en-sql-server) · [Procedimiento y alcance](docs/REAL_ENGINE_LABS.md#reanudación-de-transferencias-en-sql-server-y-oracle)
2. Extender Production Guardian a las rutas de administración y tareas pendientes. El monitor comprueba la identidad de la sesión y la consulta activa. El programador vuelve a validar los perfiles aprobados antes de escribir. La creación de bases vuelve a comprobar la sesión, la cuenta y la transacción. El diseñador de SQL Server vincula la creación y eliminación de relaciones a los objetos revisados y comprueba su identidad durante la transacción. Siguen la cobertura en otros motores y las demás rutas administrativas. [Pruebas del diseñador](docs/TEST_MATRIX.md#en-desarrollo--creación-y-eliminación-revisadas-de-claves-foráneas-en-sql-server) · [Pruebas de sesión y tareas](docs/TEST_MATRIX.md#en-desarrollo--control-de-sesiones-y-tareas-programadas)
3. Completar la verificación de comparación y despliegue. Los pares arbitrarios, los resultados SQL y las tareas guardan informes HTML con cobertura por lado. Quedan ampliar las pruebas nativas por motor y validar el despliegue por ambiente con roles efectivos. [Pruebas de comparación](docs/TEST_MATRIX.md#en-desarrollo--informes-de-tablas-y-consultas-comparadas) · [Comparativa por IDE](docs/COMPARATIVA_IDES_0.19.134.md)
4. Implementar CLI/MCP reutilizando servicios del núcleo sin depender de Swing. Avanzar también en análisis semántico, recuperación y regresiones de rendimiento.
5. Cerrar al final la firma verificable, la caducidad y la cadena de confianza de distribución cuando esté disponible la autoridad de firma. Las pruebas de instalación y actualización que se puedan ejecutar sin esa autoridad continúan en paralelo. [Evaluación del modelo de TUF](docs/signing.md#autenticidad-del-manifiesto).

La revisión de creación y eliminación de claves foráneas se amplió a PostgreSQL en el candidato local 0.19.181. Quedan las operaciones equivalentes de otros motores y las demás rutas administrativas. [Pruebas del candidato](docs/TEST_MATRIX.md#en-desarrollo--creación-y-eliminación-revisadas-de-claves-foráneas-en-postgresql)

## Reglas de continuidad

- No eliminar funcionalidades existentes ni modificar bases reales durante pruebas.
- No declarar una capacidad como terminada por compilar o por pasar un mock.
- Toda operación larga debe poder cancelarse, liberar recursos y conservar resultados anteriores sin presentarlos como actuales.
- Toda modificación de migración debe invalidar aprobaciones anteriores.
- No hacer `push` ni publicar remotamente sin autorización expresa.
