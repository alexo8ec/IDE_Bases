# Matriz de pruebas de AdisDB

## 0.19.197 · Resultados cargados y transferencia recurrente

- La prueba gráfica al 200 % comparó dos resultados H2 después de cerrar la sesión. Conservó los valores que habían sido cargados, identificó la cobertura parcial, suprimió las ausencias indeterminadas y mantuvo el informe disponible sin acciones de escritura. [Prueba gráfica](../build/qa-workflows-019197/cached-ui-final.log)
- MySQL 8.4.13 y PostgreSQL 16.9 con TLS verificaron altas y actualizaciones elegidas en ambos sentidos, rechazo de lecturas parciales, cambios concurrentes y rollback del lote. El recorrido hacia PostgreSQL usó una cuenta lectora en MySQL y una cuenta con `SELECT`, `INSERT` y `UPDATE` en el esquema de prueba. El programador completó una sincronización después de que PostgreSQL agotó la espera en el primer intento. [Resultado nativo](../build/qa-workflows-019197/native-final.log)
- Una receta recurrente MySQL → PostgreSQL se detuvo por una restricción `CHECK` en un proceso separado. El ejecutor conservó 301 filas padre y 250 hijas, bloqueó el reintento hasta la revisión y recuperó 51 filas pendientes. La siguiente ejecución programada añadió dos filas nuevas. La repetición insertó cero y dejó verificadas las 302 relaciones. [Escenario reproducible](../tests/com/nexodb/db/NativeCrossEngineComparisonTest.java)
- La regresión de CLI en MySQL 8.4.13 verificó selección, códigos de salida, aprobación obsoleta, rollback y privacidad de la bitácora. [Regresión MySQL](../build/qa-workflows-019197/mysql-cli.log)
- La suite completa de Windows terminó con código 0 y la comparación de resultados cargados pasó también como prueba dirigida sobre el JAR final. [Suite de Windows](../build/qa-workflows-019197/windows-tests-final.log)
- El JAR final devuelve 0.19.197 y se creó con Java 17 en Windows. Quedan fuera de esta prueba los paquetes del actualizador, las rutas de sincronización que incluyan otros motores y los arranques en macOS y Linux. [Compilación](../build/qa-workflows-019197/final/compile.log)

## 0.19.196 · Conversiones y restauración programada

- Las pruebas de servidor usaron bases temporales, datos sintéticos y Java 17 en Windows. Los perfiles PostgreSQL usaron TLS, lectura del esquema de origen y escritura en la base de destino. SQL Server LocalDB usó autenticación integrada en una instancia desechable. [Pruebas reproducibles](../tests/com/nexodb/db/NativePortableBackupTasksTest.java)
- PostgreSQL 16.9 restauró dos veces un respaldo programado hacia otra base, con filas, clave foránea y vista verificadas. Una referencia externa detuvo una restauración adicional, conservó sus filas y exigió revisión. PostgreSQL → H2 conservó UUID, JSON y sus valores predeterminados además del texto sin límite. H2 → PostgreSQL verificó UUID, JSON nativo y cero duplicados al repetir. [Salida de PostgreSQL](../build/qa-navicat-019196/postgres.log)
- SQL Server LocalDB 17.00.4025 verificó dos restauraciones del mismo respaldo en otra base con tablas relacionadas, clave foránea activa y vista. La copia a H2 conservó el `UNIQUEIDENTIFIER` y su valor predeterminado. [Salida de LocalDB](../build/qa-navicat-019196/sqlserver.log)
- MySQL 8.4.13 verificó recurrencia, retención, restauración con roles limitados y rechazo de archivos alterados. H2 y SQLite conservaron el valor exacto `18446744073709551615` y omitieron la fila al repetir la copia. [Salida de MySQL](../build/qa-navicat-019196/mysql.log)
- En PostgreSQL y SQL Server se rechazó antes de escribir un manifiesto válido por tamaño y SHA-256 que declaraba otro motor. La CLI también pasó la creación de un respaldo SQLite y la restauración aprobada. [Prueba de CLI](../build/qa-navicat-019196/task-cli.log)
- `test.ps1` terminó con código 0 en Windows. Después de incorporar la comprobación de motor en el manifiesto se recompiló el JAR y se repitieron las pruebas dirigidas de PostgreSQL, LocalDB, MySQL y la CLI. La CLI del JAR final devuelve 0.19.196. [Suite de Windows](../build/qa-navicat-019196/windows-tests.log) · [Compilación](../build/qa-navicat-019196/compile.log)
- Quedan sin verificar los ciclos de claves foráneas en restauraciones repetidas de SQL Server, la restauración programada en Oracle y los paquetes del candidato en macOS y Linux.

## 0.19.195 · Respaldo y restauración programados

- MySQL Community 8.4.13 con TLS y MariaDB 10.4.32 y 12.3.3 ejecutaron tres respaldos programados con un rol `SELECT, SHOW VIEW` en el origen. El programador avanzó la fecha y conservó dos parejas de SQL y manifiesto. Se volvió a abrir el almacén de tareas para ejecutar la restauración vencida con un rol limitado al destino. [MySQL](../build/qa-backup-parity-019195/mysql-8413.log) · [MariaDB 10.4](../build/qa-backup-parity-019195/mariadb-10432-final.log) · [MariaDB 12.3](../build/qa-backup-parity-019195/mariadb-1233-final.log)
- En los tres servidores se verificaron las filas relacionadas, la clave foránea, la vista remapeada, el texto Unicode y los bytes binarios. El informe registró el destino y el SHA-256. Un manifiesto alterado y un SQL modificado fueron rechazados sin sobrescribir una edición del destino. [Prueba reproducible](../tests/com/nexodb/db/NativeMysqlBackupTasksTest.java)
- La prueba dirigida de la CLI en SQLite creó el respaldo y ejecutó una tarea aprobada. Comprobó la recuperación de las filas relacionadas y la ruta del informe con el SHA-256, el destino y la exclusión de valores. [Prueba CLI](../build/qa-backup-parity-019195/task-cli.log)
- El mismo JAR repitió la comparación y la sincronización por CLI en MySQL 8.4.13 y MariaDB 12.3.3. Pasaron la selección, la detección de revisiones obsoletas y la auditoría sin valores. [MySQL](../build/qa-backup-parity-019195/mysql-sync-cli.log) · [MariaDB](../build/qa-backup-parity-019195/mariadb-sync-cli.log)
- La suite completa de Windows pasó con Java 17. El JAR devuelve 0.19.195 desde la CLI. [Suite de Windows](../build/qa-backup-parity-019195/windows-tests.log) · [Compilación](../build/qa-backup-parity-019195/compile.log)

## 0.19.194 · Comparación y sincronización por CLI

- MySQL Community 8.4.13 con TLS y MariaDB 12.3.3 verificaron el flujo en servidores desechables de Windows. Se usaron procesos separados para generar y aplicar cada aprobación. Las pruebas cubrieron diferencias con código 3, rechazo con código 5 por selección distinta, cambio concurrente o repetición, y código 7 cuando la bitácora ya existe. Pasaron la escritura selectiva, las altas, el conflicto de unicidad y la privacidad de HTML y JSONL. [MySQL](../build/qa-datacompare-cli-019194/mysql-compare-cli.log) · [MariaDB](../build/qa-datacompare-cli-019194/mariadb-compare-cli-retry.log) · [Prueba reproducible](../tests/com/nexodb/db/NativeMysqlComparisonCliTest.java)
- La suite de comparación H2 cubre el informe HTML existente, la lectura parcial con código 4, la validación de opciones y la bitácora de diferencias sin SQL ni valores. La pérdida de confirmación durante una ejecución CLI se clasifica por SQLSTATE y queda pendiente de una prueba de interrupción dirigida al proceso CLI. [Pruebas H2](../build/qa-datacompare-cli-019194/compare-h2.log)
- La suite completa de Windows aprobó con Java 17. El JAR del candidato devuelve 0.19.194 desde la CLI. [Suite Windows](../build/qa-datacompare-cli-019194/windows-tests.log) · [Compilación](../build/qa-datacompare-cli-019194/compile.log)

## 0.19.193 · Paquetes y actualizador

- Los seis archivos de escritorio coinciden con las sumas SHA-256 de la entrega. El lector del actualizador selecciona correctamente sus cinco paquetes. Las notas salen del historial y conservan la entrada de la versión actual. [Informe](../dist/publication-report.json) · [Verificación del lector](../build/qa-release-019193/update-manifest-check-fixed.log)
- Arrancó el lanzador portable Windows x64. La actualización de 0.19.186 a 0.19.193 pasó en una instalación temporal. La prueba gráfica del candidato final comprobó la primera fila, el botón de informe y la vuelta al mapeo y a las fuentes a 480 × 350 y escala del 200 %. [Paquetes y arranque](../build/qa-release-019193/packages-checked-fixed.log) · [Actualización](../build/qa-release-019193/windows-transition-fixed.log) · [Prueba gráfica](../build/qa-release-019193/windows-comparison-fixed.log)
- Debian 12 instaló sobre la 0.19.181 los DEB definitivos de x64 y ARM64, abrió la CLI con una cuenta estándar y aprobó la misma prueba del comparador al 200 %. Antes de la corrección, ambas arquitecturas reproducían la fila recortada. [Debian x64](../build/qa-release-019193/debian-x64-fixed/debian-console.log) · [Debian ARM64](../build/qa-release-019193/debian-arm64-fixed/debian-console.log)
- Los ZIP de macOS Intel y Apple Silicon contienen un ejecutable del procesador esperado y el JAR de escritorio verificado. Quedan pendientes el arranque gráfico en macOS y la firma pública.

## 0.19.192 · Cambio de base PostgreSQL y comparador compacto

- PostgreSQL 16.9 con TLS verificó el selector con un nombre sensible a mayúsculas, el clic en el Explorador y un `USE` seguido de `SELECT current_database()`. Los tres recorridos usaron conexiones nuevas al mismo servidor temporal. La pestaña de resultados conservó el nombre de su base. La prueba del lector añade identificadores entre comillas y rechazo de directivas mal formadas. [Prueba nativa](../build/qa-oracle-developer-019192/postgres-switch-final.log) · [Código de la prueba](../tests/com/nexodb/db/PostgresSupportTest.java)
- La prueba de escritorio del comparador a 480 × 350 y escala FlatLaf al 200 % verificó la primera fila de diferencias, la visibilidad del informe y el rechazo de un resultado de comparación obsoleto en Windows. Los cinco trabajos remotos de 0.19.191 fallaron en ese recorrido. [Regresión local](../build/qa-oracle-developer-019192/comparison-200.log) · [Ejecución remota](https://github.com/alexo8ec/IDE_Bases/actions/runs/48044583148)
- Se verificó la condición de publicación con dos diferencias reales entre revisiones. El cambio exclusivo del informe y la matriz de pruebas conserva el candidato. Una diferencia de código requiere recompilarlo. El push sigue protegido frente a cambios que lleguen durante el paso final.
- La suite de Windows y el mismo ejecutor gráfico que usa GitHub Actions pasaron. El candidato local incluye el instalador y el ZIP de Windows, y paquetes para Linux y macOS en x64 y ARM64. Se verificaron los manifiestos, SHA-256, CPU y contenido de los paquetes. El ZIP de Windows arrancó con su runtime. [Puerta gráfica](../build/qa-oracle-developer-019192/desktop-gate-windows.log) · [Paquetes](../build/qa-oracle-developer-019192/packages-checked.log)
- El actualizador reemplazó el ZIP estable 0.19.186 por el candidato final 0.19.192 en una instalación temporal de Windows y limpió sus archivos de trabajo. [Prueba del salto](../build/qa-oracle-developer-019192/windows-final-transition.log) · [Candidato local](../build/qa-oracle-developer-019192/final-release/dist/)

### Oracle Free 23.26.4

- El rol de PDB con acceso limitado verificó el plan estimado y sus predicados. Una función de prueba con efecto lateral permitió comprobar que Oracle preparó el plan sin ejecutar el SELECT. El esquema del editor se conservó.
- Desde CDB$ROOT se comprobó que el diseño excluye la semilla, rechaza un cambio con revisión antigua y alterna la PDB entre montada, abierta en lectura y abierta en lectura/escritura. Se usó una imagen descartable. [Resultados de PDB y plan](../build/qa-oracle-toolbar-native/oracle-dev-019192-verify/debian-console.log)
- La exportación e importación Data Pump y la observación de una variable PL/SQL siguen pendientes de un ciclo nativo completo. En los primeros ensayos Data Pump no confirmó el final del trabajo y Probe no se detuvo en la línea indicada. Después de ajustar ambas rutas, el Oracle Free descartable dejó de completar el arranque tanto en modo acelerado como en emulación de CPU. La última ejecución validó los hashes de entrada y se detuvo antes de ejecutar los ensayos. [Prueba reproducible](../tests/com/nexodb/db/NativeOracleDeveloperTest.java) · [Último arranque](../build/qa-oracle-developer-019192/oracle-final-tcg.log)

## 0.19.191 · Firmas por dialecto

Se usaron instancias locales aisladas y objetos sintéticos. Las pruebas dirigidas cargaron el JAR candidato con SHA-256 `3d039c490a6694b1404f58cb5e6d4c0680a3ec2d12ef0bfddbc1f3018aa0add2`. El recorrido Oracle arrancó en una máquina virtual Debian x64 con una imagen Oracle Free fijada por digest. [Cotejo de compilaciones](../build/qa-datagrip-019191/jar-comparison.json)

| Motor y entorno | Recorrido verificado |
|---|---|
| PostgreSQL 16.9 en Windows | Se verificaron OID, dominios y arreglos, argumentos por nombre y opcionales, funciones anidadas, casos inciertos y rechazo de un rol auxiliar distinto. La ventana mostró candidatas y texto completo copiable al 200 %. La comparación aplicó el DDL selectivo en una transacción y comprobó los datos existentes. [Firmas](../build/qa-datagrip-019191/postgres-routine-final.log) · [DDL](../build/qa-datagrip-019191/postgres-schema-compare-final.log) |
| MySQL Community 8.4.13 en Windows | Distinguió funciones homónimas de dos bases, tipos decimales en llamadas anidadas, columnas, conversiones explícitas, ampliación de enteros y candidatas en una llamada incompleta o con modificadores de tipo inválidos. El catálogo del editor se conservó al usar una conexión auxiliar. [MySQL](../build/qa-datagrip-019191/mysql-routine-final.log) |
| MariaDB 10.4.32 en Windows | Repitió el escenario de MySQL con el controlador de MariaDB. El laboratorio desactiva E/S nativa para evitar un fallo del binario de prueba durante el arranque. [MariaDB](../build/qa-datagrip-019191/mariadb-routine-final.log) |
| SQL Server LocalDB 17.0.4025.3 en Windows | Confirmó nombres de tres partes, alias de tipo, retornos de tabla, argumentos Unicode y anidados, ampliación de enteros, usuario efectivo y base del editor. La ventana al 200 % abrió la firma con su menú y mostró la candidata de una llamada incompleta con el nuevo atajo. [LocalDB](../build/qa-datagrip-019191/sqlserver-routine-final.log) |
| Oracle Free 23.26.4 en Debian x64 | Conectó a `FREEPDB1` con un usuario con permiso de ejecución sobre el paquete de prueba. Comprobó dos sobrecargas, argumento opcional, nombre explícito, llamadas anidadas, ausencia de una función privada y rechazo de una sesión auxiliar de otro usuario. [Oracle](../build/qa-datagrip-019191/oracle-routine-final.log) |

La cobertura por dialecto corresponde a las expresiones verificadas. La inferencia para nombres dinámicos y tipos complejos, y la refactorización por identidad de sobrecarga, conservan sus criterios pendientes. [Criterios globales](CRITERIOS_PENDIENTES.md#b-editor-conexiones-y-administración)

La suite de Windows se completó en dos tramos con el JAR final después de un vencimiento inicial en la prueba visual de historial Git. Pasaron la navegación entre archivos con F12, el renombrado revisado, la validación de deriva y el autocompletado por ámbito. [Primer tramo](../build/qa-datagrip-019191/windows-suite-final-prefix.log) · [Segundo tramo](../build/qa-datagrip-019191/windows-suite-resumed.log)

Los cinco paquetes de escritorio y el instalador de Windows quedaron en el candidato local con nombres fijos. Se verificaron el manifiesto del canal beta, los tamaños, los SHA-256 y el contenido de los paquetes. El ZIP Windows x64 arrancó con el runtime incluido. Para los DEB y los ZIP de macOS se comprobaron la arquitectura nativa, los permisos y el JAR. El arranque gráfico de esta versión en macOS sigue pendiente. [Candidato local](../build/qa-datagrip-019191/dist/channels/beta/) · [Verificación de paquetes](../build/qa-datagrip-019191/packages-final.log)

## 0.19.190 · Zoom del 80 % en macOS

El candidato usa el JAR con SHA-256 `d47f47668eca04e020a945780a26385b0d136f823745615ac45e406bd44806e1`. Las 1.412 entradas coinciden con la compilación de la suite de Windows. [Cotejo](../build/qa-scale-019190/jar-comparison.json)

- La prueba de apariencia comprueba que el ajuste predeterminado o inválido en macOS selecciona el 80 % y que los valores explícitos de 85 %, 90 % y 125 % se conservan. También comprueba el regreso a **Predeterminado**. Windows y Linux esperan el 100 % predeterminado. [Prueba de apariencia](../tests/com/nexodb/ui/AppearanceZoomTest.java)
- El ZIP de Windows arrancó con su runtime, la suite terminó con código 0 y la actualización de la beta 0.19.189 a 0.19.190 pasó en una instalación temporal. [Arranque](../build/qa-scale-019190/windows-native.log) · [Suite](../build/qa-scale-019190/windows-suite.log) · [Actualización](../build/qa-scale-019190/windows-update.log)
- En Debian 12 x64 y ARM64, una cuenta estándar desempaquetó el candidato, abrió el runtime incluido y obtuvo la versión 0.19.190. Ambos casos verificaron el zoom de Linux al 100 % y la política de escalas definida en la prueba. [x64](../build/qa-scale-019190/debian-x64/debian-console.log) · [ARM64](../build/qa-scale-019190/debian-arm64/debian-console.log)
- Los cinco paquetes pasaron la verificación de SHA-256, versión y contenido. Las dos variantes macOS conservaron el indicador de alta resolución y pasaron la inspección de permisos y CPU. [Paquetes](../build/qa-scale-019190/packages-final.log)
- El recorrido gráfico de la barra de consultas espera el 80 % en los runners macOS de Intel y Apple Silicon. La ejecución visual de esta revisión queda pendiente en ambos. [Prueba de la barra](../tests/com/nexodb/ui/QueryCommandBarWindowTest.java) · [Ejecutor de escritorio](../tools/verify-desktop.py)

[Manifiesto beta local](../dist/channels/beta/update-manifest.json) · [Evidencia y huellas](../build/qa-scale-019190/evidence.json)

## 0.19.189 · Escala y paquetes de escritorio

El candidato de escritorio parte de `cd790be`. Los cinco paquetes contienen el JAR con SHA-256 `0e2138b37ee857e17892666720c030dd37f4cac7f20f59cf3e91502252af2892`. La compilación de la suite de Windows coincidió en las 1.412 entradas del JAR. [Cotejo](../build/qa-scale-019189/jar-comparison.json)

| Escenario | Verificación |
|---|---|
| Selección de escala | Las pruebas verifican la política de macOS del 85 % y la de Windows/Linux del 100 %, el zoom explícito, la recuperación de una preferencia inválida y la opción de restaurar el valor predeterminado. Se comprobaron la fuente del editor, los iconos propios y la estabilidad al cambiar de tema. [Prueba](../tests/com/nexodb/ui/AppearanceZoomTest.java) |
| Barra de consultas | En Windows, la prueba contra el candidato pasó con la escala predeterminada. Verificó que los menús y las acciones de overflow siguen accesibles al reducir a 980 × 680, que las pestañas conservan su estado y que soltar un archivo abre otra consulta. Los runners macOS incluyen el mismo recorrido con el 85 % predeterminado. [Prueba](../tests/com/nexodb/ui/QueryCommandBarWindowTest.java) · [Ejecutor](../tools/verify-desktop.py) |
| Windows x64 | `test.ps1` terminó con código 0. Se verificó la versión del instalador y arrancó el ZIP con su runtime incluido. La actualización del ZIP beta 0.19.188 a 0.19.189 pasó con una instalación temporal. [Suite](../build/qa-scale-019189/windows-suite.log) · [Arranque](../build/qa-scale-019189/windows-native.log) · [Actualización](../build/qa-scale-019189/windows-update.log) |
| Debian 12 x64 y ARM64 | En máquinas virtuales desechables, una cuenta estándar desempaquetó la beta 0.19.188 y la reemplazó por la 0.19.189. Los runtimes de ambos paquetes devolvieron su versión y verificaron los zooms predeterminado, 85 %, 90 %, 125 % e inválido. El lanzador en la ruta normal de instalación inició la 0.19.189 como usuario estándar. [x64](../build/qa-scale-019189/debian-x64-repeat/debian-console.log) · [ARM64](../build/qa-scale-019189/debian-arm64-repeat/debian-console.log) |
| macOS Intel y Apple Silicon | Se verificaron el SHA-256, CRC, versión del bundle, ejecutables, permisos y arquitectura Mach-O, y que ambos bundles marcan `NSHighResolutionCapable`. Quedan la prueba en pantalla Retina y la notarización. [Verificación de paquetes](../build/qa-scale-019189/packages-final.log) |

El candidato usa los mismos nombres de paquete y manifiesto en el canal beta. El canal estable conserva sus archivos. [Manifiesto beta](../dist/channels/beta/update-manifest.json) · [Evidencia y huellas](../build/qa-scale-019189/evidence.json)

## 0.19.187 · Alcance de la sincronización

### Ensayos adicionales sobre el mismo JAR

Se repitieron los ensayos sobre el JAR 0.19.187 con SHA-256 `7386d5edb23ee954d8d5904665f96ee0aec9dba1105279861800f8ba8d9cbd3f` desde la revisión `b236624f4c2067b13b0f3784016722aadadc5095`. Los cambios de esta repetición se limitan a las pruebas y su documentación. La compilación de Windows generó un archivo con marcas de tiempo nuevas y las mismas 1.412 entradas byte por byte. [Huella y registros](../build/qa-excellence-019187-oracle/evidence.json) · [Cotejo de entradas](../build/qa-excellence-019187-oracle/build-comparison.json)

| Escenario | Resultado |
|---|---|
| Cierre después del commit real en Oracle Free 23.26.4 | En Debian 12 x64 con Oracle JDBC 23.5.0.24.07, el proceso hijo escribió como usuario local de `FREEPDB1` con `CREATE SESSION`, sin roles y con `SELECT` e `INSERT` en las tablas sintéticas y `SELECT` en el marcador. Después de interrumpir el proceso se comprobaron 250 padres y cero hijos. La reapertura reconoció las 250 filas del diario sin acuse, insertó las 352 pendientes y verificó 301 relaciones compuestas. La repetición insertó cero filas y cotejó los 602 registros. Se conservaron los nombres exactos de Oracle en la fuente SQLite. [Registro](../build/qa-excellence-019187-oracle/oracle-crash-repeat-debian-console.log) · [Ejecutor del laboratorio](../build/qa-excellence-019187-oracle/oracle-crash-share/verify.sh) |
| Promoción por TLS en staging PostgreSQL 16.9 | En Windows x64 con JDBC 42.7.7, la CLI aplicó una migración con un rol autorizado a escribir en el esquema de prueba y verificó la estructura, la fila esperada y el historial. El rol de lectura se rechazó con `42501`. También se rechazó el cambio del SQL aprobado y el bloqueo concurrente. Una verificación sin filas revirtió la migración y la repetición aplicó cero cambios. El mismo ejecutor comprobó la pérdida de una sesión titular y la restauración del respaldo. [Registro](../build/qa-excellence-019187-oracle/staging.log) · [Ejecutor](../tools/verify-postgres-diagram.py) |
| Arranque de paquetes macOS Intel y Apple Silicon | Ambos lanzadores del candidato remoto 0.19.187 iniciaron su runtime incluido y devolvieron la versión esperada. El paso de ventanas se omitió porque la prueba anterior de firma presentaba un manifiesto sintético con una sola descarga heredada de Windows. La prueba corregida incluye los cinco paquetes esperados y comprueba la selección por plataforma. Queda ejecutar la prueba gráfica con esta corrección en ambos runners. [Intel](https://github.com/alexo8ec/IDE_Bases/actions/runs/47974899593/job/147172989927) · [Apple Silicon](https://github.com/alexo8ec/IDE_Bases/actions/runs/47974899593/job/147172990075) |
| Firma del actualizador con claves de laboratorio | `UpdateServiceTest` confirmó con claves efímeras la firma Ed25519, caducidad, canal, detección de alteraciones y rechazo de retrocesos. El manifiesto público devolvió 0.19.186 y su archivo `.proof` devolvió HTTP 404. El instalador de Windows 0.19.186 rastreado en el repositorio informa `NotSigned`. El requisito de firma pública permanece abierto. [Registro](../build/qa-excellence-019187-oracle/update-trust.log) · [Comprobación pública](../build/qa-excellence-019187-oracle/public-trust.json) |
| Suite Windows | La primera ejecución de `test.ps1` agotó el tiempo de espera del menú contextual del diseñador de relaciones. Se repitió esa prueba y se completaron las restantes contra el JAR archivado con código 0. La prueba de firma corregida se ejecutó también de forma independiente. [Primera ejecución](../build/qa-excellence-019187-oracle/windows.log) · [Reanudación](../build/qa-excellence-019187-oracle/windows-resumed.log) |

Para reproducir el staging, ejecuta `python tools/verify-postgres-diagram.py --scenario staging --pg-bin <bin> --jdbc-driver <jdbc.jar> --jar <candidato.jar>` con Java 17, PostgreSQL 16.9 y OpenSSL. El ejecutor crea un clúster local temporal y genera sus propias credenciales y certificado para verificar el nombre del servidor.

Para reproducir Oracle, compila `SandboxProvidersTest`, `NativeCheckpointLoadTest` y `NativePostgresDiagramForeignKeysTest` contra el candidato y ejecuta `SandboxProvidersTest --oracle-crash-fixture <puerto> <marcador> <ojdbc11.jar> <directorio-nuevo>` con `-Dadisdb.test.sqlite.driver=<sqlite-jdbc.jar>`. El PDB de laboratorio prepara dos usuarios locales, `ADISDB_CHECKPOINT_OWNER` y `ADISDB_CHECKPOINT_WRITER`, y asocia el marcador de 32 caracteres hexadecimales a `ADISDB_CHECKPOINT_OWNER.CHECKPOINT_FIXTURE_MARKER`. Usa las variables sintéticas `ADISDB_CHECKPOINT_OWNER_PASSWORD` y `ADISDB_CHECKPOINT_WRITER_PASSWORD`. El ejecutor exige el número de versión, la edición, el PDB y el marcador antes de crear los objetos. [Clase de prueba](../tests/com/nexodb/db/SandboxProvidersTest.java) · [Comando del laboratorio](../build/qa-excellence-019187-oracle/oracle-crash-share/verify.sh)

### Ensayos previos del candidato

**Base** `467bd7f6e8f7e3f1239981705bd95ca6e1e3be01`. El manifiesto del commit y el manifiesto público de `main` devolvieron 0.19.186. La ejecución remota falló en la prueba gráfica del comparador y se omitieron la verificación nativa y la publicación del workflow. Los ensayos siguientes son locales y usan el JAR `AdisDB-0.19.187-candidato.jar`, SHA-256 `7386d5edb23ee954d8d5904665f96ee0aec9dba1105279861800f8ba8d9cbd3f`. [Ejecución remota 0.19.186](https://github.com/alexo8ec/IDE_Bases/actions/runs/47963067981) · [Huella del candidato](../build/qa-excellence-019187/evidence.json) · [Parche](../build/qa-excellence-019187/candidate-source.patch)

| Escenario | Evidencia |
|---|---|
| Reproducción en la 0.19.186 | El JAR extraído del ZIP Windows rastreado, SHA-256 `8f3f4f0445fb62664ab03e41da7353d4e51419f7f75b5eba75e36c371f1b2cc5`, permitió una inserción después de añadir una columna con default al destino sin variar las filas revisadas. El ensayo desechable falló en la aserción que exigía bloquearla. [Registro](../build/qa-excellence-019187/mysql-baseline.log) |
| MySQL Community 8.4.13 y MariaDB Community 10.4.32 | En Windows x64 con Connector/J 26.10.0 y MariaDB Connector/J 3.5.11, respectivamente, la revisión bloqueó cambios de definición en ambos extremos, un rol activo distinto y una escritura con claves foráneas desactivadas. Una nueva revisión insertó solo la fila válida y verificó su relación. También pasaron la selección, el rollback, la cancelación, el respaldo programado y la sincronización por lotes de 20.573 filas. El ensayo MySQL usó permisos en las bases de la prueba. MariaDB usó la cuenta administradora del servidor temporal. [MySQL](../build/qa-excellence-019187/mysql-verified.log) · [MariaDB](../build/qa-excellence-019187/mariadb-verified.log) |
| Cierre después del commit real en MySQL | El proceso hijo confirmó 250 padres y terminó antes de registrar el avance. El diario quedó en `RUNNING` con `pendingCommit=250`. La reapertura reconoció los commits sin acuse, insertó las 352 filas restantes y comprobó 301 relaciones con clave compuesta. Un segundo recorrido encontró 301 coincidencias en cada tabla e insertó cero filas. [Registro](../build/qa-excellence-019187/mysql-verified.log) · [Prueba](../tests/com/nexodb/db/SandboxProvidersTest.java) |
| Cierre después del commit real en SQL Server 2022 CU15 Developer | Servidor 16.0.4145.4 en contenedor de Ubuntu 22.04.5 dentro de Debian 12 x64, JDBC 13.2.1 y escritor con lectura e inserción por tabla. Se comprobó que la cuenta carecía de permiso para crear tablas y de acceso al rol `sysadmin`. Conservó 250 filas confirmadas, recuperó 352, verificó 301 relaciones compuestas y la repetición insertó cero filas. El ejecutor verificó SHA-256 del mismo JAR. [Registro](../build/qa-excellence-019187/sqlserver-crash-debian-console.log) · [Ejecutor](../build/qa-excellence-019187/sqlserver-crash-share/verify.sh) |
| Reanudación en SQL Server LocalDB 17.0.4025.3 | Windows x64, controlador 13.2.1 y escritor restringido. Se verificaron 50.002 filas de origen con cambios concurrentes y 4.038 ms de espera JDBC inyectada. De las 2.019 búsquedas JDBC, 2.016 fueron agrupadas. [Registro](../build/qa-excellence-019187/localdb-checkpoint-final.log) |
| Regresión de editor PostgreSQL 16.9 | El candidato pasó firmas nativas y el recorrido de ventana al 200 % en Windows. Se comprobó la resolución de tipos y el rechazo de un cambio de rol. [Registro](../build/qa-excellence-019187/postgres-routine-final.log) |
| Comparador a escala alta | El JAR publicado reprodujo el recorte de la comparación parcial en una ventana de 480 × 350 unidades lógicas al 200 %. El JAR candidato mostró una fila íntegra de diferencias y el botón de informe completo. La prueba verificó que el HTML se guardó sin valores privados. [Base](../build/qa-excellence-019187/compact-baseline.log) · [Candidato](../build/qa-excellence-019187/compact-final.log) · [Prueba](../tests/com/nexodb/ui/MappedComparisonWindowTest.java) · [Vista local](../build/qa-excellence-019187/compact-comparison.png) |
| Compilación y suite general de Windows | `./test.ps1` compiló con Microsoft OpenJDK 17.0.20.1 y terminó con código 0. SHA-256 del JAR generado y del candidato coinciden. [Registro](../build/qa-excellence-019187/windows-final.log) · [Huella](../build/qa-excellence-019187/evidence.json) |

### Reproducir el ensayo de sincronización

Desde la raíz del repositorio, usa Java 17 y Python. El ejecutor inicializa sus propios directorios de datos y arranca el servidor en un puerto local aleatorio. Sustituye las rutas de binarios por las de esas mismas versiones cuando estén en otra ubicación.

```powershell
.\build.ps1 -BuildRoot build/qa-excellence-019187/rebuild
$app = 'build/qa-excellence-019187/rebuild'
python tools/verify-mariadb-desktop.py --scenario sync --engine mysql --server-bin build/qa-query-engine-next/mysql-8.4.13-winx64/bin --jdbc-driver build/drivers/mysql-connector-j-26.10.0.jar --sqlite-driver build/sqlite-test.jar --jar "$app/nexodb-studio.jar" --libraries "$app/lib"
python tools/verify-mariadb-desktop.py --scenario sync --engine mariadb --server-bin 'C:/xampp/mysql/bin' --jdbc-driver build/drivers/mariadb-java-client-3.5.11.jar --jar "$app/nexodb-studio.jar" --libraries "$app/lib"
```

Los otros escenarios nativos se reproducen con `tools/verify-localdb-diagram.ps1 -Scenario Checkpoint` y `tools/verify-postgres-diagram.py --scenario routine --scale 2`. Indica el JAR y sus bibliotecas, el controlador de cada motor y, para PostgreSQL, la carpeta de binarios del servidor. Ambos ejecutores crean su propio servidor temporal. [SQL Server LocalDB](../tools/verify-localdb-diagram.ps1) · [PostgreSQL](../tools/verify-postgres-diagram.py)

Para repetir el cierre después del commit en un contenedor propio, ejecuta `SandboxProvidersTest --docker SQLSERVER` como en el laboratorio de CI. En un SQL Server Developer desechable ya iniciado en un puerto local no estándar, ejecuta `SandboxProvidersTest --sqlserver-crash-fixture <puerto> <marcador> <mssql-jdbc.jar> <directorio-nuevo>`. La opción usa el marcador hexadecimal de 32 caracteres de `master.dbo.adisdb_checkpoint_marker`, la credencial de preparación `MSSQL_SA_PASSWORD` y el controlador SQLite fijado por `-Dadisdb.test.sqlite.driver`. Crea y usa una cuenta separada para la escritura y exige que el proceso termine tras el primer commit. [Clase de prueba](../tests/com/nexodb/db/SandboxProvidersTest.java) · [Compilación y comando del laboratorio](../.github/workflows/labs.yml)

## 0.19.186 · Editor y comparación estructural

| Escenario | Evidencia |
|---|---|
| Índice y renombrado de un proyecto local | La prueba distingue esquemas, columnas y llamadas homónimas, comprueba el ámbito de un alias anidado y bloquea el renombrado de una sobrecarga o tras aparecer un nuevo archivo SQL. [Prueba](../tests/com/nexodb/db/ComparisonAndSymbolsTest.java) |
| Navegación en el editor de proyecto | F12 desde un uso calificado abre y selecciona su declaración en otro archivo. [Prueba gráfica](../tests/com/nexodb/ui/SqlProjectPanelTest.java) |
| Tipos y firmas PostgreSQL 16.9 | El servidor temporal verificó funciones anidadas, operaciones numéricas, argumentos variádicos expandidos y explícitos, precedencia y ambigüedad de conversiones. El editor muestra el detalle de firmas largas. [Prueba nativa](../tests/com/nexodb/db/NativePostgresRoutineSignatureTest.java) · [Prueba gráfica](../tests/com/nexodb/ui/NativeRoutineSignatureWindowTest.java) |
| Comparación y migración PostgreSQL 16.9 | La ventana preparó un borrador con cambios de tipo, nulabilidad, texto sensible a mayúsculas y una columna nueva. El gestor aplicó las entradas marcadas a una tabla con datos y conservó la columna desmarcada, la columna exclusiva del destino y los datos. Un dominio quedó para revisión manual. Un ensayo con un fallo al final verificó la reversión de los cambios anteriores. [Prueba nativa](../tests/com/nexodb/ui/NativePostgresSchemaComparisonTest.java) |
| Regresión del comparador MySQL | La ventana conserva los resultados de columnas de la tabla seleccionada si el controlador deniega la lectura de índices. [Prueba gráfica](../tests/com/nexodb/ui/ComparisonWindowTest.java) |
| Actualizador de Windows y Debian | Windows verificó la transición desde la 0.19.185 en una instalación desechable y arrancó el paquete nuevo con el runtime incluido. Debian 12 x64 y ARM64 desempaquetaron ambas versiones en máquinas virtuales y ejecutaron la CLI con una cuenta sin privilegios. [Windows](../build/qa-release-019186-checked/update-check.log) · [Debian x64](../build/qa-release-019186-checked/debian-x64/debian-console.log) · [Debian ARM64](../build/qa-release-019186-checked/debian-arm64/debian-console.log) |
| Paquetes de escritorio | El actualizador verificó la selección y SHA-256 de las cinco plataformas. La comprobación de arquitectura y contenido incluyó macOS Intel y Apple Silicon. Queda pendiente arrancar este candidato en macOS. [Verificación de paquetes](../build/qa-release-019186-checked/package-check.log) · [Reporte de publicación](../dist/publication-report.json) |
| Suite de Windows | `test.ps1` terminó con código 0. Las 1.390 entradas del JAR de la suite coinciden byte a byte con las del JAR empaquetado. [Suite](../build/qa-release-019186-checked/windows-suite.log) · [Cotejo](../build/qa-release-019186-checked/build-content-check.log) |

## 0.19.185 · Paridad MySQL y MariaDB

| Escenario | Evidencia |
|---|---|
| MySQL 8.4.13 y MariaDB 10.4.32 | Ambos motores recorrieron 20.573 filas origen con clave compuesta, insertaron 260 filas y resolvieron el conflicto a favor del origen. El segundo recorrido en modo bidireccional añadió dos filas exclusivas a la primera tabla y la repetición dejó los datos sin cambios. [MySQL](../build/qa-release-019185/mysql-final.log) · [MariaDB](../build/qa-release-019185/mariadb-final.log) |
| Interrupción y lotes confirmados | Tras un conflicto en un lote posterior quedaron 256 altas confirmadas. La tarea exigió revisión y una nueva ejecución completó las 14 restantes. Se verificaron también el reintento tras un bloqueo de InnoDB, la pausa después de terminar el proceso y el rechazo de cambios en la receta o en las tablas. [Prueba nativa](../tests/com/nexodb/db/NativeMysqlRowSynchronizationTest.java) |
| Comparación de esquemas | En ambos motores se detectaron la definición distinta de una vista, el cambio de orden de dos disparadores y la definición de un evento deshabilitado. El guardado de una rutina con definición desactualizada se rechazó. Después, el reemplazo aprobado aplicó el cuerpo de origen a la rutina de destino. [MySQL](../build/qa-release-019185/mysql-final.log) · [MariaDB](../build/qa-release-019185/mariadb-final.log) |
| Respaldo y restauración | Cada motor comprobó tres respaldos, retención de dos, sumas SHA-256, restauración programada en otra base de prueba y rechazo de un respaldo editado. [Prueba nativa](../tests/com/nexodb/db/NativeMysqlRowSynchronizationTest.java) |
| Actualización de Debian x64 y ARM64 | Debian 12 desempaquetó la 0.19.185 sobre la 0.19.184 con una cuenta sin privilegios y ejecutó la CLI con el runtime incluido, en máquinas virtuales separadas. [x64](../build/qa-release-019185/debian-x64/debian-console.log) · [ARM64](../build/qa-release-019185/debian-arm64/debian-console.log) |
| Suite de Windows | `test.ps1` terminó con código 0. Coinciden las 1.375 entradas de archivo del JAR de la suite y del JAR empaquetado. [Suite](../build/qa-release-019185/windows-suite.log) · [Cotejo](../build/qa-release-019185/build-content-check.log) |
| Paquetes y actualización de Windows | Se comprobó la selección de la descarga y su hash para las cinco plataformas. El paquete de Windows arrancó con el runtime incluido y la transición desde la 0.19.184 pasó en una instalación desechable. Los paquetes de macOS Intel y Apple Silicon pasaron la revisión de arquitectura e integridad. Queda pendiente la comprobación visual en Retina. [Prueba del actualizador](../build/qa-release-019185/update-check.log) · [Paquetes](../build/qa-release-019185/package-check.log) |

## 0.19.184 · Sincronización recurrente y comparación de esquemas

| Escenario | Evidencia |
|---|---|
| MySQL 8.4.13 y MariaDB 10.4.32 | Ambas instancias temporales verificaron aprobación persistente, reintento tras un bloqueo de InnoDB, repetición sin cambios, rechazo ante deriva de tablas o del archivo y pausa después de terminar el proceso durante una escritura. Al reabrir la tarea, la fila seguía intacta y la tarea exigía revisión. [MySQL](../build/qa-release-019184-final/mysql-final.log) · [MariaDB](../build/qa-release-019184-final/mariadb-final.log) |
| Integridad de filas y esquemas | Los mismos laboratorios validaron la cancelación y la reversión del lote, la detección de una fila editada antes de eliminarla, la eliminación de una sola fila seleccionada, la sustitución de un índice, la conservación de un índice adicional y la ejecución de un borrador para una rutina invocadora nueva. [Prueba](../tests/com/nexodb/db/NativeMysqlRowSynchronizationTest.java) |
| Permiso de lectura de índices | La ventana de comparación conservó el estado de columnas de la tabla seleccionada y mostró **Sin revisar** para los índices tras una denegación del controlador. [Prueba](../tests/com/nexodb/ui/ComparisonWindowTest.java) · [Captura](../build/qa-release-019184-final/comparison-window.png) |
| Actualización de Windows y Debian | Se verificó la sustitución de la versión 0.19.183 en una instalación de prueba de Windows. El ZIP inició 0.19.184 con su runtime. Debian 12 x64 y ARM64 desempaquetaron 0.19.184 sobre 0.19.183 con una cuenta sin privilegios y ejecutaron la CLI con el runtime incluido. [Windows](../build/qa-release-019184-final/update-check.log) · [Debian x64](../build/qa-release-019184-final/debian-x64/debian-console.log) · [Debian ARM64](../build/qa-release-019184-final/debian-arm64-retry/debian-console.log) |
| Suite de Windows | `test.ps1` terminó con código 0. Las 1.367 entradas de archivo del JAR de la suite coincidieron con las del JAR empaquetado. [Suite](../build/qa-release-019184-final/windows-suite.log) · [Cotejo](../build/qa-release-019184-final/build-content-check.log) |
| Selección e integridad del actualizador | Se comprobaron las cinco selecciones de plataforma, sus tamaños y SHA-256, el instalador de Windows, los permisos, la arquitectura y el JAR de los paquetes macOS y Debian. La prueba visual en hardware Retina queda pendiente. [Paquetes](../build/qa-release-019184-final/package-check.log) · [Manifiesto](../dist/update-manifest.json) |

## 0.19.183 · Zoom y sincronización selectiva

| Escenario | Evidencia |
|---|---|
| Zoom en Windows | Prueba de 80 % y 125 %, recuperación al valor predeterminado con una preferencia inválida, conservación al cambiar de tema y tamaño de la fuente SQL. La prueba de geometría comprueba el recorte a un monitor secundario. La ventana de revisión de IA pasó al 200 % con el JAR final. [Prueba de escala](../tests/com/nexodb/ui/AppearanceZoomTest.java) · [Prueba gráfica](../build/qa-release-019183/zoom-ai-200.log) |
| Suite de Windows | `test.ps1` completó con código 0. Las entradas del JAR de la suite coincidieron con las del JAR empaquetado. [Suite](../build/qa-release-019183/windows-suite.log) · [Cotejo](../build/qa-release-019183/zoom-ai-200.log) |
| MariaDB 10.4.32 y JDBC 3.5.11 | En una instancia temporal se aplicaron dos filas elegidas con claves compuestas, Unicode y binarios. Se conservaron las filas sin elegir. Se comprobó que la deriva, la cancelación, el motor no transaccional y una comparación incompleta impiden la escritura. Una colisión de clave única revirtió la actualización previa del mismo lote. [Prueba](../tests/com/nexodb/db/NativeMysqlRowSynchronizationTest.java) · [Registro](../build/qa-release-019183/mariadb-sync.log) |
| MySQL 8.4.13 y Connector/J 26.10.0 | El mismo recorrido pasó con un usuario limitado a las bases del ensayo y una sesión abierta sin catálogo. Se verificó el cambio de catálogo en el servidor y la reversión ante conflictos. [Registro](../build/qa-release-019183/mysql-sync.log) |
| Tareas y recuperación en MySQL y MariaDB | Tres ejecuciones por motor produjeron respaldos verificables con retención de dos. Una tarea de SQL restauró en otra base y después rechazó el archivo modificado. [MySQL](../build/qa-release-019183/mysql-sync.log) · [MariaDB](../build/qa-release-019183/mariadb-sync.log) |
| macOS | La matriz de escritorio incluye el caso predeterminado y los zooms explícitos. Queda ejecutar el paquete con una pantalla Retina real y comprobar el diseño en Intel y Apple Silicon. |
| Artefactos de escritorio | Cinco paquetes con nombres fijos, sumas SHA-256 y el mismo JAR. El instalador y el arranque del paquete Windows se verificaron en este equipo. Linux x64/ARM64 y macOS Intel/Apple Silicon aprobaron la comprobación de arquitectura, permisos, integridad y dependencias. [Paquetes](../build/qa-release-019183/package-check.log) · [Arranque Windows](../build/qa-release-019183/windows-launch.log) · [Manifiesto](../dist/update-manifest.json) |

## 0.19.182 · Actualización de escritorio

| Escenario | Evidencia |
|---|---|
| Transición de Windows 0.19.181 → 0.19.182 | El actualizador sustituyó los archivos en una instalación desechable y comprobó el marcador de versión y el lanzador de destino. El ZIP nuevo arrancó por separado con su runtime incluido. [Transición](../build/qa-release-019182/update-check.log) · [Arranque](../build/qa-release-019182/windows-launch.log) |
| Manifiesto y paquetes | Se validaron las cinco selecciones por plataforma, SHA-256, tamaño, arquitectura, permisos y el JAR incorporado. El JAR de los paquetes coincide con el de la suite. Respecto al candidato anterior cambian la versión y el historial incorporado. [Paquetes](../build/qa-release-019182/package-check.log) · [Manifiesto final](../build/qa-release-019182/manifest-final-check.log) · [Cotejo](../build/qa-release-019182/build-content-check.log) |
| Transición de Debian 12 x64 y ARM64 | Un usuario sin privilegios desempaquetó cada `.deb` sobre 0.19.181 en una raíz desechable. La CLI devolvió 0.19.182 con el JAR y el runtime extraídos de la instalación actualizada. [x64](../build/qa-linux-x64/run-update-019182-x64-final/debian-console.log) · [ARM64](../build/qa-linux-x64/run-update-019182-arm64-final/debian-console.log) |
| Suite de Windows | `test.ps1` terminó con código 0 y comprobó la versión, el historial, el actualizador y las regresiones de la aplicación de escritorio. [Registro](../build/qa-release-019182/windows-suite.log) |
| macOS Intel y Apple Silicon | Se comprobó el contenido de ambos ZIP. El arranque, la actualización y el Llavero quedan pendientes de ejecución en macOS. |

## En desarrollo · Creación y eliminación revisadas de claves foráneas en PostgreSQL

| Escenario | Evidencia |
|---|---|
| PostgreSQL 16.9 y JDBC 42.7.14 con TLS | El clúster desechable rechazó las aprobaciones emitidas antes de recrear una tabla padre o una clave. Verificó cambios de rol, la denegación a un lector, el uso único, la conservación de filas y la eliminación de una restricción diferible. [Prueba](../tests/com/nexodb/db/NativePostgresDiagramForeignKeysTest.java) |
| Diseñador en Windows al 200 % | El JAR que se incluyó en los paquetes pasó la creación, modificación y eliminación desde la ventana. Se verificaron el SQL y el rol visibles, la cancelación, la navegación entre esquemas y la ubicación del botón dentro del área útil. [Registro gráfico](../build/qa-postgres-relationship/postgres-diagram-final.log) · [Registro JDBC](../build/qa-postgres-relationship/postgres-guard-final.log) |
| Windows x64 | El instalador declara 0.19.181, el ZIP inicia con el runtime incluido y la prueba comprobó sus módulos criptográficos. [Instalador y runtime](../build/qa-postgres-relationship/windows-package-check.log) · [Arranque del ZIP](../build/qa-postgres-relationship/windows-launch.log) |
| H2 al 200 % | El JAR final conservó arrastrar columnas, el valor predeterminado **No**, la ejecución confirmada, la salida SQL sin ejecución y el diseño del lienzo. [Registro](../build/qa-postgres-relationship/h2-final-window.log) |
| Suite general de Windows | `test.ps1` terminó con código 0. El JAR de la suite y el empaquetado solo difieren en el ajuste de la ventana del diseñador. La prueba nativa de PostgreSQL y la regresión gráfica en H2 se ejecutaron con el JAR empaquetado. [Suite](../build/qa-postgres-relationship/windows-suite.log) · [Cotejo de clase y JAR](../build/qa-postgres-relationship/build-check.log) |
| Archivos para Windows, Linux y macOS | Los cinco archivos de plataforma incluyen el JAR final exacto. Se verificaron SHA-256, ejecutables por arquitectura y bibliotecas de conexión. Los ZIP de macOS Intel y Apple Silicon quedan pendientes de arranque en macOS. [Registro de archivos](../build/qa-postgres-relationship/archive-check.log) · [SHA-256 de la entrega](../build/qa-postgres-relationship/final-dist/SHA256SUMS.txt) |
| Debian 12 x64 y ARM64 | Cada archivo `.deb` pasó SHA-256, desempaquetado aislado y arranque del lanzador como usuario sin privilegios. La CLI devolvió 0.19.181 en ambas arquitecturas. [x64](../build/qa-linux-x64/run-postgres-relationship-x64/debian-console.log) · [ARM64](../build/qa-linux-x64/run-postgres-relationship-arm64/debian-console.log) |

## En desarrollo · Creación y eliminación revisadas de claves foráneas en SQL Server

| Escenario | Evidencia |
|---|---|
| Aprobación y permisos | La prueba usa dos conexiones de laboratorio. Recrea una tabla padre y después una restricción con el mismo nombre. Exige rechazar ambas revisiones obsoletas. También comprueba el borrado de una restricción deshabilitada, la conservación de los datos y la auditoría de cada cambio. El rol de modificación puede eliminar la clave y el servidor exige lectura para validar las filas al crearla. [Prueba](../tests/com/nexodb/db/NativeSqlServerDiagramCatalogTest.java) |
| LocalDB 17.0.4025.3 y Windows al 200 % | Pasaron la navegación entre esquemas, la creación de tablas y claves, la edición con reasignación del destino y la eliminación de una clave. El diálogo mostró la cuenta efectiva y dejó **No** seleccionado. Una cuenta con un alias diferente en la base destino comprobó que la revisión obtiene el usuario de esa base sin mover el editor. La cancelación conservó la relación. [Registro](../build/qa-reviewed-fk/localdb-release.log) |
| SQL Server 2022 CU15 Developer y Debian al 200 % | El mismo recorrido pasó en un servidor desechable con el JAR final. Verificó el cambio entre esquemas, las aprobaciones obsoletas, los permisos efectivos, el alias de usuario en la base destino, la cancelación y la restauración del catálogo original de la sesión. [Registro](../build/qa-oracle-toolbar-native/sqlserver-reviewed-fk-release/debian-console.log) |
| Compilado local | El JAR entregado coincide byte por byte con el del laboratorio final. El cotejo con el JAR de la suite general de Windows confirmó que las diferencias se limitan a la identificación del usuario destino y a la traducción de su etiqueta. Ambos cambios se probaron por separado. [Cotejo](../build/qa-reviewed-fk/release-check.log) |
| Suite general de Windows | `test.ps1` terminó con código 0 con los servicios de prueba en loopback. Incluyó el diagrama al 200 %, las claves foráneas de H2 y la revisión de credenciales. [Registro](../build/qa-reviewed-fk/windows-suite-loopback.log) |
| Reanudación en el compilado final | SQL Server 2022 CU15 Developer volvió a verificar las 50.002 filas con un usuario de permisos restringidos, cambios concurrentes y demora TCP añadida. Completó 2.016 de 2.019 consultas por clave en grupos. [Registro](../build/qa-oracle-toolbar-native/sqlserver-reviewed-fk-release/debian-console.log) |

## En desarrollo · Informes de tablas y consultas comparadas

| Escenario | Evidencia |
|---|---|
| PostgreSQL 16.9 con TLS | La comparación emparejó claves leídas en órdenes opuestos. Verificó 205 diferencias y el conteo por columna con una muestra de 200. Probó un lado parcial, el límite justo al final de la consulta, el escape de un alias en HTML y el rechazo de una lectura binaria que excedía el presupuesto. [Registro](../build/qa-mapped-comparison/postgres-final.log) |
| H2 y automatización | Se verificaron rutas completas y parciales desde la CLI y el programador. La CLI conservó el JSON y devolvió `4` para el resultado parcial. La tarea registró `INCOMPLETE` y dejó los dos informes. El HTML excluyó el SQL, las claves y los valores de prueba. [Regresión](../tests/com/nexodb/db/ComparisonAndSymbolsTest.java) |
| Ventana al 200 % | Con una comparación en curso, se editó el SQL y se descartó el resultado anterior. La comparación siguiente mostró que un lado era parcial, dejó visible una fila y exportó mediante el selector de archivos. Escribir un nuevo límite deshabilitó la exportación. [Prueba](../tests/com/nexodb/ui/MappedComparisonWindowTest.java) |
| Debian 12 x64 y ARM64 | Ambos `.deb` contienen el JAR revisado. `dpkg` instaló cada paquete, el lanzador arrancó con una cuenta sin privilegios y la ventana de comparación al 200 % guardó el informe HTML. [x64](../build/qa-linux-x64/run-mapped-compare-x64/debian-console.log) · [ARM64](../build/qa-linux-x64/run-mapped-compare-arm64/debian-console.log) · [Contenido](../build/qa-mapped-comparison/artifact-check.log) |

## En desarrollo · Creación de bases desde el Explorador

| Escenario | Evidencia |
|---|---|
| PostgreSQL 16.9 con TLS | El clúster desechable verificó la creación con el nombre exacto, el rechazo de duplicados y de identificadores demasiado largos, solo lectura, transacción y cambio de rol o sesión física. El servidor también rechazó un rol sin `CREATEDB`. Una pérdida de respuesta simulada después de aplicar la creación dejó la operación como indeterminada, con una huella común para aprobación y resultado. [Registro](../build/qa-create-database/postgres.log) |
| Ventana del Explorador | En PostgreSQL, al 200 %, la revisión mostró cuenta y SQL, conservó Cancelar por defecto, rechazó el nombre escrito con mayúsculas distintas y creó la base aprobada. [Prueba](../tests/com/nexodb/ui/NativeDatabaseCreationWindowTest.java) |
| MySQL 8.4.13 y MariaDB 12.3.3 | Los ensayos desechables verificaron nombre exacto, duplicados, límite del identificador, cambio de catálogo y Auto-commit desactivado tanto mediante JDBC como directamente en el servidor. [MySQL](../build/qa-create-database/mysql.log) · [MariaDB](../build/qa-create-database/mariadb.log) |
| SQL Server 2022 CU15 Developer | La instancia desechable en Debian verificó nombre exacto, duplicados, límite de 123 caracteres con el nombre de registro generado e `IMPLICIT_TRANSACTIONS ON`. [Registro](../build/qa-oracle-toolbar-native/sqlserver-create-database/debian-console.log) |
| Compilación y suite de Windows | `test.ps1` terminó con código 0 desde la ruta de OneDrive. El JAR de la suite y el del candidato probado en los motores contienen los mismos 1.331 archivos con las mismas huellas. [Suite Windows](../build/qa-create-database/windows-suite.log) · [Comparación de JAR](../build/qa-create-database/build-content-check.log) |
| Snowflake | Se conserva la acción. Queda verificar la cuenta, los roles secundarios y el caso de transacción abierta en una cuenta desechable. |

## En desarrollo · Llavero de macOS y reconexión

| Escenario | Resultado |
|---|---|
| Edición y recuperación de credenciales | El doble del Llavero distingue una entrada ausente, guardada e inaccesible. Un archivo DPAPI de prueba con una entrada ilegible se conservó al guardar con el campo vacío. Se devolvió una solicitud de credencial al intentar conectar y se probó el borrado explícito de una sola entrada. [Contrato del Llavero](../tests/com/nexodb/util/SecretStoreTest.java) · [Regresión del formulario](../tests/com/nexodb/ui/ConnectionFeedbackTest.java) |
| Sesión activa y reconexión de la revisión | MySQL 8.4.13 y MariaDB 12.3.3, con servidores y cuentas desechables en Windows, verificaron que guardar el perfil intacto conserva la sesión JDBC, que la reconexión recupera una contraseña guardada y que un rechazo sin contraseña abre un único aviso para volver a ingresarla. [MySQL](../build/qa-macos-credential-edit/mysql-native.log) · [MariaDB](../build/qa-macos-credential-edit/mariadb-native.log) |
| Compilados locales de la revisión para Mac | Ambos ZIP 0.19.181 pasaron la comprobación de CRC, SHA-256, JAR del candidato, arquitectura del runtime y versión de la aplicación. Se mantiene pendiente comprobar el arranque y el acceso al Llavero real en macOS. [Verificación de paquetes](../build/qa-macos-credential-edit/package-check.log) |
| Contrato del Llavero | El doble de prueba verificó el envío de la credencial por entrada estándar, el guardado con lectura posterior, la lectura de entradas antiguas, Unicode, valores vacíos y la distinción entre entrada ausente y Llavero bloqueado. [Prueba](../tests/com/nexodb/util/SecretStoreTest.java) |
| Reconexión con contraseña faltante | En Windows, MySQL 8.4.13 y MariaDB 12.3.3 rechazaron una credencial vacía de prueba. El IDE pidió la contraseña una vez, abrió la sesión con la cuenta esperada y guardó el valor ingresado. [MySQL](../build/qa-keychain-reconnect/mysql-reentry.log) · [MariaDB](../build/qa-keychain-reconnect/mariadb-reentry.log) |
| Candidatos macOS | Los ZIP Intel y Apple Silicon contienen el JAR revisado y Java 17 de su arquitectura. Coinciden con sus SHA-256. Quedan el arranque en macOS y la prueba del Llavero real mediante `-Dadisdb.test.nativeMacKeychain=true` en `SecretStoreTest`. [Verificación de paquetes](../build/qa-keychain-reconnect/package-check.log) |

## En desarrollo · Control de sesiones y tareas programadas

| Escenario | Evidencia |
|---|---|
| Consulta reemplazada y permisos | PostgreSQL 16.9 sobre TLS local rechazó una revisión de la misma sentencia tras reiniciarla, un cambio de rol y una reconexión. Un rol limitado pudo cancelar una consulta ordinaria y la conexión del cliente quedó abierta. El servidor denegó cancelar la consulta de un superusuario. [Registro](../build/qa-server-control/postgres-final.log) |
| Cancelación sin desconectar | MySQL 8.4.13, MariaDB 12.3.3 y H2 interrumpieron la consulta de prueba y conservaron la conexión. El cierre posterior se ejecutó como una acción aparte. [MySQL](../build/qa-server-control/mysql-final.log) · [MariaDB](../build/qa-server-control/mariadb-final.log) · [H2](../build/qa-server-control/h2-final.log) |
| Cierre en SQL Server | LocalDB 17.0.4025.3 y SQL Server 2022 CU15 Developer rechazaron una petición de cancelación y una revisión con identidad antigua. La conexión solo se cerró tras confirmar el cierre de la sesión observada. [LocalDB](../build/qa-server-control/localdb.log) · [Servidor](../build/qa-oracle-toolbar-native/sqlserver-oracle-activity-final/debian-console.log) |
| Identidad de consulta Oracle | Oracle Free 23.26.4 canceló por `SQL_ID` y mantuvo la sesión. Después confirmó el cierre explícito del destino. [Registro](../build/qa-oracle-toolbar-native/sqlserver-oracle-activity-final/debian-console.log) |
| Perfil modificado en una tarea | H2 confirmó que el programador bloquea un script si cambia su perfil de escritura y una migración si cambia su destino mientras se prepara la conexión. Continuaron pasando la recuperación por interrupción y el bloqueo entre ejecutores. [Prueba](../tests/com/nexodb/db/ScheduledTaskProcessLockTest.java) · [Batería Windows](../build/qa-server-control/windows-suite.log) |
| Selección en el escritorio | En una ventana real con H2, el monitor deshabilitó las acciones sobre la conexión propia. Tras ordenar las filas, se seleccionó otra sesión y se rechazó la confirmación de cierre. La conexión seleccionada siguió abierta. [Registro](../build/qa-server-control/window-final.log) |

## En desarrollo · Respaldo SQL desde el editor

En MariaDB 12.3.3 se seleccionaron una tabla y su disparador. El IDE propuso tres tablas adicionales antes de guardar. Cancelar la confirmación dejó el destino vacío. El respaldo de prueba restauró 1.205 filas vinculadas, rechazó una fila huérfana y ejecutó el disparador sobre la tabla auxiliar. [Registro nativo](../build/qa-related-sql-backup/mariadb-native.log)

En Windows con MariaDB 12.3.3 y JDBC 4.0.0, el editor rechazó el respaldo sintético cuyo `CREATE TABLE` tenía otro nombre, antes de pedir autorización de escritura. Con el respaldo original, el importador verificó 1.205 filas de la tabla principal, claves foráneas y disparadores. También pasaron las pruebas de diagnóstico de claves foráneas y de respaldos de solo datos. [Registro](../build/qa-backup-editor-review/windows-native.log)

## En desarrollo · Reanudación en Oracle y SQL Server

| Escenario | Evidencia |
|---|---|
| Volumen, latencia y permisos | SQLite → LocalDB 17.0.4025.3. Se reanudaron dos tablas de 25.001 filas después de confirmar 750. Una sesión independiente borró, editó e insertó filas. Se comprobó la reposición, la conservación de los cambios y las 25.001 relaciones compuestas. En 43 s se hicieron 2.019 consultas por clave, de las cuales 2.016 fueron agrupadas. El ensayo añadió 4.038 ms de espera en llamadas JDBC. [Registro](../build/qa-sqlserver-checkpoint-load/localdb-restricted.log) |
| Oracle Free 23.26.4 | SQLite → Oracle con `CREATE SESSION` y permisos de objeto `SELECT` e `INSERT` sobre las tablas del ensayo. Al recibir `ORA-00054`, el reintento conservó las 750 filas confirmadas. Tras liberar el bloqueo, verificó 50.002 filas de origen y 25.001 relaciones. [Registro](../build/qa-oracle-toolbar-native/oracle-checkpoint-native/debian-console.log) |
| Oracle con demora TCP y selector de esquema | La misma transferencia pasó en 109,9 s con demora variable. Al 200 %, **Consulta SQL** cambió entre dos esquemas de Oracle y la consulta devolvió los datos del esquema solicitado. [Registro](../build/qa-oracle-toolbar-native/oracle-checkpoint-network-toolbar/debian-console.log) |
| SQL Server 2022 CU15 Developer | SQLite → SQL Server de servidor con un usuario sin acceso a una tercera tabla. La reanudación verificó 50.002 filas de origen en 116,1 s con demoras TCP y JDBC, más cambios de la sesión concurrente. [Registro](../build/qa-oracle-toolbar-native/sqlserver-checkpoint-native/debian-console.log) |
| Bloqueo del registro en Windows | El ensayo abre el archivo con un modo que impide reemplazarlo. Después de liberar el archivo se guarda el avance. Mientras el bloqueo persiste se conserva el contenido anterior. [Prueba](../tests/com/nexodb/db/RelatedTransferCheckpointTest.java) |

Ambos escenarios entraron en los laboratorios de CI. Queda ejecutar la matriz del próximo candidato de distribución. [Laboratorios](REAL_ENGINE_LABS.md#reanudación-de-transferencias-en-sql-server-y-oracle)

## 0.19.181 · Pestañas SQL independientes

| Flujo | Verificación |
|---|---|
| Barra y editor | Una fila contiene consultas y herramientas. Se comprobó que el editor ocupa el contenido de la pestaña seleccionada. |
| Estado de las consultas | Dos consultas H2 con límites distintos conservan opciones y resultados al alternar. También se comprobó que la cuadrícula de la primera sigue activa después de volver. |
| Cierre y escala | Se cerró una consulta vacía con su propio botón. Las pestañas vecinas conservaron sus resultados y los controles siguieron accesibles al 200 %. |

[Prueba de escritorio](../tests/com/nexodb/ui/QueryCommandBarWindowTest.java)

La prueba de escritorio verifica archivos SQL con nombres Unicode, extensiones en mayúsculas, archivos ya abiertos, varios archivos y conservación del texto anterior. En Debian x64 un gesto real de arrastre con la lista de archivos de Java abrió una consulta nueva. [Registro](../build/qa-linux-x64/run-native-drag-019181/debian-console.log) En MariaDB 12.3 se generó un respaldo de prueba, se rechazó una copia con el nombre alterado en CREATE TABLE y se restauró su original con las relaciones y los disparadores. [Prueba](../tests/com/nexodb/db/SqlTransferIntegrationTest.java) · [Registro](../build/qa-flat-sql-tabs-019181/mariadb-backup.log)

## 0.19.180 · Barra de consulta por motor

| Motor | Escenario verificado |
|---|---|
| MySQL Community 8.4.13 | Con un usuario restringido se eligió una base desde la barra y la consulta confirmó el contexto efectivo. [Registro](../build/qa-query-engine-019180/mysql-workbench-final.log) |
| MariaDB | El selector cambió a la base de prueba y `DATABASE()` confirmó el destino de la consulta. [Registro](../build/qa-query-engine-019180/maria-toolbar-final.log) |
| SQL Server LocalDB 17.0.4025.3 | Cambió de `master` al catálogo de prueba y `DB_NAME()` verificó dónde se ejecutó la consulta. [Registro](../build/qa-query-engine-019180/sqlserver-toolbar.log) |
| PostgreSQL 16.9 | Con TLS se identificó la base de la conexión y se conservó al intentar elegir otro nombre desde el editor. La consulta se ejecutó en el contexto original. [Registro](../build/qa-query-engine-019180/postgres-toolbar.log) |
| H2 y SQLite | Dos esquemas H2 devolvieron valores distintos en tablas homónimas. Se abrió SQLite como archivo fijo y la consulta leyó su propia fila. [Prueba](../tests/com/nexodb/ui/QueryEngineToolbarWindowTest.java) |
| Oracle | Queda pendiente el ensayo con dos esquemas. El laboratorio agotó su tiempo al cargar la imagen de Oracle Free antes de abrir el servidor. [Registro](../build/qa-oracle-toolbar-native/oracle-offline-default/debian-console.log) |

En Windows se probó la actualización desde 0.19.179 y se repitieron el cambio de idioma y el diseño al 200 % con el JAR final. El manifiesto y las huellas se verificaron para Windows x64, Debian x64 y ARM64 y macOS Intel y Apple Silicon. [Verificación de distribución](../build/qa-query-engine-019180/package-check.log)

En Debian 12 ARM64 se instaló el paquete final con `dpkg`, se verificó la extracción con un usuario restringido y se ejecutaron las pruebas de la barra con H2 y SQLite en el escritorio. [Consola](../build/qa-linux-x64/run-toolbar-arm64-019180/debian-console.log)

## 0.19.179 · Barra de contexto de Consulta SQL

| Flujo | Criterio de aceptación |
|---|---|
| Barra y altura del editor | Las acciones aparecen en la barra global y la consulta recupera una fila. Al activar otra herramienta se muestran las acciones generales. [Prueba](../tests/com/nexodb/ui/QueryCommandBarWindowTest.java) |
| Opciones por consulta | Dos consultas H2 con límites distintos devuelven una y dos filas. Al alternar las pestañas se conservan las cuadrículas, los límites y el modo de solo lectura. |
| Ventana compacta | A 980 × 680 y 200 %, **Más acciones** y **Conexiones** conservan sus controles y accesos. |

## 0.19.178 · Búsqueda de datos y revisión de migraciones

| Flujo | Evidencia |
|---|---|
| Búsqueda en ventana compacta | A 900 × 620 y 200 %, H2 verificó los botones visibles, el filtro, el progreso y la apertura por teclado. Dos tablas diferenciadas por mayúsculas conservaron sus propias columnas. La búsqueda leyó las filas confirmadas y el editor retuvo su transacción sin confirmar. [Prueba](../tests/com/nexodb/ui/DataSearchWindowTest.java) |
| Búsqueda y cancelación en PostgreSQL | PostgreSQL 16.9 con TLS comprobó el esquema y los identificadores, detectó la consulta de búsqueda que esperaba un bloqueo, la canceló y conservó la sesión titular. Al cambiar a un rol restringido, la búsqueda rechazó la conexión auxiliar con otra identidad. [Prueba](../tests/com/nexodb/ui/NativePostgresDataSearchWindowTest.java) · [Registro](../build/qa-data-search-next/postgres-native-search-observed.log) |
| MCP por entrada y salida estándar | La prueba negoció el protocolo, comprobó el esquema de salida, limitó cada trama y rechazó rutas, escrituras, claves duplicadas y mensajes demasiado anidados. La salida solo contiene los campos declarados. [Verificador](../tools/verify-mcp-migration.py) |
| Aprobación MCP | Un sandbox real de H2 generó una aprobación que el servidor reconoció. Editar `up.sql` invalidó la aprobación y la identidad del ensayo quedó fuera de la salida. El verificador acepta `--h2-driver build/h2-test.jar`. [Datos generados de ensayo](../labs/mcp/CreateMigrationApproval.java) |

## 0.19.177 · Consultas y planes nativos de MongoDB

| Flujo | Evidencia |
|---|---|
| Reproducción con la versión anterior | En MongoDB Community 8.0.17 con Java Sync Driver 5.4.0, la 0.19.176 falló al invocar métodos a través de una clase interna del controlador. [Registro](../build/qa-mongo-native-next/native-window.log) |
| Lectura y agregación | Un rol de lectura listó la colección, consultó documentos con proyección y orden y agregó tres resultados con límite. El servidor rechazó insertar un documento desde esa cuenta. El explorador rechazó `$out` y `$merge` con la cuenta administradora. [Prueba](../labs/mongo/NativeMongoExplainTest.java) |
| Plan y métricas | La colección temporal pasó de escanear 1.000 documentos a examinar uno con el índice. Se verificó la selección de modo y el total de 1.000 documentos al terminar la prueba. [Interpretación de planes MongoDB](https://www.mongodb.com/docs/v8.0/tutorial/analyze-query-plan/) |
| Escritorio | Al 200 % en Windows, se verificaron conexión y consulta en pestañas, disponibilidad del botón para un perfil de lectura, visibilidad del plan y exactitud del resumen. [Prueba](../labs/mongo/NativeMongoExplainWindowTest.java) · [Captura](../build/qa-mongo-native-next/native-window/mongo-plan.png) |
| Paquetes | Pasó la actualización 0.19.176 → 0.19.177 en Windows. Cinco paquetes del actualizador tienen el JAR verificado. Debian 12 x64 y ARM64 instalaron el paquete, lo extrajeron con una cuenta sin privilegios y ejecutaron el lanzador. [Verificación](../build/qa-mongo-query-plans-019177/package-check.log) · [Debian x64](../build/qa-linux-x64/run-exact-x64-019177/debian-console.log) · [Debian ARM64](../build/qa-linux-x64/run-exact-arm64-019177/debian-console.log) |

Ejecuta [el laboratorio MongoDB](../tools/verify-mongo-desktop.py) indicando `--mongod`, `--drivers`, `--jar`, `--report` y, para comprobar la ventana, `--graphical`. Crea una instancia temporal en loopback con datos y roles generados para la prueba.

## 0.19.176 · Revisión SQL y bloqueos de PostgreSQL

| Flujo | Evidencia |
|---|---|
| Revisión local del borrador | PostgreSQL, MySQL y SQL Server. Cubre CTE, secuencias, cambios de sesión, comentarios ejecutables, bloqueos, funciones calificadas y límites de tamaño. [Prueba](../tests/com/nexodb/db/AiProposalReviewTest.java) |
| Asistente en ventana compacta | Proveedor HTTP simulado en Windows al 200 %. Se comprueban el acceso a la configuración, la visibilidad del editor y de la revisión y la actualización tras editar. La prueba verifica que las filas y el contador de llamadas conservan su valor durante la revisión local. [Prueba gráfica](../tests/com/nexodb/ui/AiRequestReviewWindowTest.java) |
| Espera real de PostgreSQL | PostgreSQL 16.9 y JDBC 42.7.7 con TLS en un clúster temporal. La prueba comprueba los PID reales bajo el rol activo y el fin de la espera al liberar la transacción. [Prueba nativa](../tests/com/nexodb/db/NativePostgresLockMonitorTest.java) · [Prueba gráfica](../tests/com/nexodb/ui/NativePostgresLockMonitorWindowTest.java) |
| Extracción de Debian sin privilegios | Se reprodujo en Debian x64 y ARM64 con 0.19.175. La instalación normal configuró el paquete. La extracción temporal falló en los directorios de licencias de Java. [x64](../build/qa-linux-x64/run-exact-x64-019175/debian-console.log) · [ARM64](../build/qa-linux-x64/run-exact-arm64-019175/debian-console.log) |

Ejecuta el [laboratorio PostgreSQL](../tools/verify-postgres-diagram.py) con `--scenario locks`. AdisDB muestra las relaciones de espera disponibles bajo el rol activo. [Información de sesiones](https://www.postgresql.org/docs/16/monitoring-stats.html) · [Procesos bloqueadores](https://www.postgresql.org/docs/16/functions-info.html)

## 0.19.175 · Tareas guardadas en la CLI y empaquetado Debian

| Flujo | Resultado | Evidencia |
|---|---|---|
| Ejecutar una transferencia revisada | `PASSED` con SQLite 3.51.0 | Transfiere padre e hijo, luego vuelve a ejecutar con cero inserciones. Rechaza una ejecución simultánea, una receta cambiada y una tarea que requiere revisión tras interrupción. La salida JSON excluye el contenido de las filas. [Prueba](../tests/com/nexodb/tools/TaskCliTest.java) |
| Restaurar un respaldo desde una tarea SQL | `PASSED` con SQLite 3.51.0 | Genera el respaldo con `backup create`, ejecuta el archivo exacto aprobado por la tarea y comprueba en el destino los datos y la clave foránea. [Prueba](../tests/com/nexodb/tools/TaskCliTest.java) |
| Reproducir el fallo de instalación anterior | `FAILED` en el paquete original 0.19.173, Debian 12 x64 virtualizado | `dpkg -i` detectó que la carpeta de configuración de Java se archivó antes de su carpeta padre. El verificador de estructura ya rechaza ese orden. [Registro Debian](../build/qa-linux-x64/run-019173-stable/debian-console.log) |
| Centro de comandos en Debian a 200 % | `PASSED` con el ajuste en Debian 12 x64 virtualizado | Se reprodujo el texto cortado en el candidato anterior. La prueba de la corrección comprobó ambos renglones, selección y atajos. [Antes](../build/qa-linux-x64/run-fixed-019174/debian-console.log) · [Después](../build/qa-linux-x64/run-palette-019175/debian-console.log) |
| Cancelación durante el arranque y restauración | `PASSED` en tres ejecuciones con PostgreSQL 16.9 en Windows | El archivo de registro podía quedar abierto por un proceso hijo. El ensayo corrigió la limpieza. Restauró dos filas, canceló durante la preparación, eliminó la instancia y rechazó un respaldo alterado. La comparación del JAR confirma que solo se actualizaron las dos clases de esta corrección tras la batería general. [Fallo reproducido](../build/qa-task-cli-019175/pg-rehearsal-verified/native.log) · [Verificación final](../build/qa-task-cli-019175/pg-rehearsal-cleanup/native-3.log) · [Alcance exacto](../build/qa-task-cli-019175/final-coverage.log) |
| Paquetes y actualización | `PASSED` en Windows. Archivos Linux y macOS verificados | Las 1.299 entradas del JAR coinciden en cinco paquetes. El actualizador verificó sus SHA-256 y probó la transición de Windows desde 0.19.174. [Registro](../build/qa-task-cli-019175/package-check.log) |
| Instalación y escritorio Debian | `PASSED` en Debian 12 x64 y ARM64 virtualizados | Los dos archivos coinciden con los SHA-256 de distribución. Instalación con `dpkg`, lanzador desde una cuenta sin privilegios, cinco pruebas gráficas al 200 % y transferencia y restauración aprobadas con SQLite desde la CLI. [x64](../build/qa-linux-x64/run-x64-019175-desktop/debian-console.log) · [ARM64](../build/qa-linux-x64/run-arm64-019175-desktop/debian-console.log) |

## 0.19.174 · Centro de comandos

| Flujo | Resultado | Evidencia |
|---|---|---|
| Búsqueda, selección y apertura | `PASSED` en Windows | Palabras en distinto orden, búsqueda sin tildes, búsqueda por atajo, selección con flechas y teclas de página, ejecución con Enter y cierre con Escape. La prueba confirmó que pulsar Enter al quedar sin resultados o hacer doble clic fuera de la lista deja la ventana abierta. [Prueba](../tests/com/nexodb/ui/CommandPaletteWindowTest.java) |
| Ventana compacta | `PASSED` en Windows al 200 % | Se comprobó que no se abren duplicados y que los atajos siguen visibles. [Vista local](../build/qa-command-palette-next/palette-compact.png) |
| Distribución | `PASSED` en Windows y `BUILD_VERIFIED` en archivos de Linux y macOS | Cinco paquetes con 1.295 entradas iguales al JAR probado, transición de Windows 0.19.173 → 0.19.174, verificación de los SHA-256 y 18 archivos rastreados por Git. [Registro](../build/qa-command-palette-019174/package-check.log) |

## 0.19.173 · Comparación de planes y respaldo a ensayo

| Flujo | Resultado | Evidencia |
|---|---|---|
| Dos planes históricos | `PASSED` en LocalDB 17.0.4025.3 | Tras incorporar un índice de prueba, SQL Server capturó un plan distinto para el mismo SQL. AdisDB mostró el índice y la reducción de lecturas, conservó el conteo de ejecuciones y rechazó un identificador de plan inexistente. [Prueba](../tests/com/nexodb/db/NativeSqlServerDevOpsScopeTest.java) |
| Pantalla compacta | `PASSED` en Windows al 200 % | Los operadores quedan en su propia pestaña y el divisor permite revisar los detalles. La fila seleccionada estuvo dentro del área visible. [Vista local](../build/qa-query-store-comparison-next/query-store-comparison.png) |
| Respaldo manual hasta ensayo | `PASSED` con H2 en memoria | El diálogo leyó la base activa, creó SQL con su manifiesto, transfirió la ruta al ensayo y restauró dos filas. [Prueba de escritorio](../tests/com/nexodb/ui/WorkbenchToolsWindowTest.java) |
| Distribución | `PASSED` en Windows y `BUILD_VERIFIED` en Linux y macOS | Cinco paquetes con las mismas 1.294 entradas del JAR probado, arranque de Windows, actualización desde 0.19.172, SHA-256 y 18 archivos rastreados por Git. [Registro](../build/qa-query-store-compare-019173/package-check.log) |

Query Store registra métricas agregadas por intervalo. El comparador usa los operadores y las métricas históricas disponibles para los planes de esa consulta. [Planes registrados](https://learn.microsoft.com/en-us/sql/relational-databases/system-catalog-views/sys-query-store-plan-transact-sql?view=sql-server-ver17) · [Estadísticas históricas](https://learn.microsoft.com/en-us/sql/relational-databases/system-catalog-views/sys-query-store-runtime-stats-transact-sql?view=sql-server-ver17)

## 0.19.172 · Ensayo de restauración local

| Flujo | Resultado | Evidencia |
|---|---|---|
| Respaldo y restauración nativa | `PASSED` con PostgreSQL 16.9 en Windows | El esquema `Catálogo QA` conservó dos tablas, una vista, dos filas, texto Unicode, datos `bytea` y una clave foránea. [Prueba](../tests/com/nexodb/db/NativePostgresBackupRehearsalTest.java) |
| Restauración desde la CLI | `PASSED` en una instancia PostgreSQL temporal | `backup rehearse --pg-bin` usó una instancia nueva, restauró dos filas y eliminó su directorio al cerrar. H2 y SQLite conservaron los ensayos de la CLI. [Registro PostgreSQL](../build/qa-backup-rehearsal-019172/postgres-backup.log) |
| Panel de ensayo | `PASSED` en Windows y al 200 % | Se abrió desde el menú, presentó progreso y resultado, permitió cancelar y detectó un respaldo modificado. [Prueba gráfica](../tests/com/nexodb/ui/NativePostgresBackupRehearsalWindowTest.java) · [Vista local](../build/qa-backup-rehearsal-019172/restore-rehearsal.png) |
| Distribución | `PASSED` en Windows y `BUILD_VERIFIED` en Linux y macOS | Cinco paquetes con las mismas 1.281 entradas del JAR probado, arranque de Windows, actualización desde 0.19.171, SHA-256 y 18 archivos rastreados. [Registro](../build/qa-backup-rehearsal-019172/package-check.log) |

Repite el ensayo con [el verificador PostgreSQL](../tools/verify-postgres-diagram.py) y `--scenario backup`. Quedan la ruta Docker de esta integración, la ejecución gráfica en Linux y macOS y la recuperación a un instante.

## 0.19.171 · Relaciones entre bases y navegación por teclado

| Flujo | Resultado | Evidencia |
|---|---|---|
| Relación entre bases | `PASSED` en MariaDB 10.4.32 y Connector/J 3.5.11 | Selección de padre en otra base, columnas homónimas, clave compuesta, cancelación del primer aviso, DDL confirmado, cascada nativa y rechazo de una revisión antigua. [Prueba](../tests/com/nexodb/ui/NativeMariaDbCatalogRelationshipTest.java) |
| Cancelación con Escape | `PASSED` en MariaDB 10.4.32 | Se canceló una consulta con autocompletado pendiente y se reutilizó la sesión original. El botón también pasó. [Prueba](../tests/com/nexodb/ui/NativeMariaDbEditorCancellationTest.java) · [Regresión reproducida en 0.19.170](../build/qa-model-keyboard-019171/escape-baseline.log) |
| Operadores accesibles | `PASSED` en Windows | El plan visual presentó el operador seleccionado, actualizó sus propiedades y desplazó el área visible al recorrerlo con el teclado. [Regresión](../tests/com/nexodb/ui/ExecutionPlanPanelTest.java) |
| Distribución | `PASSED` en Windows y `BUILD_VERIFIED` en Linux y macOS | Los cinco paquetes contienen las mismas 1.276 entradas del JAR de prueba. Se comprobaron los SHA-256, el arranque de Windows, la transición desde 0.19.170 y los 18 archivos rastreados. [Registro](../build/qa-model-keyboard-019171/package-check.log) |

El [verificador de MariaDB](../tools/verify-mariadb-desktop.py) usa un directorio y puerto desechables. Ejecuta `--scenario editor` para cancelación y `--scenario diagram` para relaciones.

## 0.19.170 · Query Store y planes históricos de SQL Server

| Flujo | Resultado | Evidencia |
|---|---|---|
| Historial por base | `PASSED` en SQL Server LocalDB 17.0.4025.3 con JDBC 13.2.1 | Se comprobó la captura real, los conteos, el plan, el texto y el estado desactivado. La prueba rechazó el cambio de base y el uso de otra identidad efectiva en la conexión auxiliar. [Prueba](../tests/com/nexodb/db/NativeSqlServerDevOpsScopeTest.java) |
| Vista desde la administración | `PASSED` en Windows al 200 % | La ventana abrió el panel, seleccionó la consulta, mostró el SQL de solo lectura y abrió el plan histórico. El contador de ejecuciones de la consulta quedó igual. [Imagen](../build/qa-query-store-019170/query-store.png) |
| Distribución | `PASSED` en Windows y `BUILD_VERIFIED` en Linux y macOS | Cinco paquetes exactos con 1.271 entradas del JAR probado. Pasaron el instalador, el arranque de Windows, la actualización desde 0.19.169 y los SHA-256. [Registro](../build/qa-query-store-019170/package-check.log) |

Los servidores que exponen Query Store guardan agregados por intervalos. Para los límites y permisos del catálogo consulta el [estado de Query Store](https://learn.microsoft.com/en-us/sql/relational-databases/system-catalog-views/sys-database-query-store-options-transact-sql?view=sql-server-ver17), las [estadísticas de ejecución](https://learn.microsoft.com/en-us/sql/relational-databases/system-catalog-views/sys-query-store-runtime-stats-transact-sql?view=sql-server-ver17) y los [planes de Query Store](https://learn.microsoft.com/en-us/sql/relational-databases/system-catalog-views/sys-query-store-plan-transact-sql?view=sql-server-ver17).

## 0.19.169 · Revisión de solicitudes de IA y plazos independientes

| Flujo | Resultado | Evidencia |
|---|---|---|
| Revisión y transmisión | `PASSED` con proveedor simulado local | La interfaz requirió confirmar la solicitud actualizada, bloqueó el cambio de conexión y envió el cuerpo aprobado. Se verificaron la ausencia del token y la fila de prueba en la vista, y el registro de auditoría acotado. [Prueba gráfica](../tests/com/nexodb/ui/AiRequestReviewWindowTest.java) · [Vista al 200 %](../build/qa-ai-review-019169/ai-review.png) |
| Propuesta de SQL | `PASSED` en Windows | Abrir la propuesta entregó el borrador con la conexión original después de cambiar el contexto activo de IA. [Regresión](../tests/com/nexodb/ui/AiRequestReviewWindowTest.java) |
| Vencimientos concurrentes | `PASSED` con controlador simulado | El segundo plazo se procesó mientras la primera cancelación seguía bloqueada. La misma prueba reprodujo el retraso en 0.19.168. [Prueba](../tests/com/nexodb/util/BackgroundOperationsTest.java) · [Línea base](../build/qa-ai-review-019169/deadline-baseline.log) |
| Distribución | `PASSED` en Windows y `BUILD_VERIFIED` en Linux y macOS | Cinco paquetes exactos con 1.256 entradas del JAR probado. Pasaron el instalador, el arranque de Windows, la actualización desde 0.19.168 y los SHA-256. [Registro](../build/qa-ai-review-019169/package-check.log) |

## 0.19.168 · Operaciones en segundo plano y cancelación del editor

| Flujo | Resultado | Evidencia |
|---|---|---|
| Registro de operaciones | `PASSED` con callback lento simulado | Otra conexión avanzó durante una cancelación manual y durante un vencimiento. El reintento se habilitó cuando terminó la limpieza. La espera agotada generó una entrada consistente. [Regresión](../tests/com/nexodb/util/BackgroundOperationsTest.java) |
| Cancelación desde el editor y el historial | `PASSED` con controlador simulado | El hilo gráfico respondió mientras la cancelación permanecía bloqueada. El editor no adelantó la segunda sentencia ni aceptó otra ejecución hasta terminar. [Regresión](../tests/com/nexodb/ui/QueryBatchTest.java) |
| Cancelación nativa | `PASSED` en PostgreSQL 16.9 | Una consulta real sobre TLS se canceló en el servidor. El editor reutilizó el mismo proceso PostgreSQL y devolvió el resultado de una consulta posterior. [Registro](../build/qa-operations-019168/postgres.log) |
| Cancelación con bloqueo de fila | `PASSED` en SQL Server LocalDB 17.0.4025.3 | Una transacción mantuvo la fila bloqueada mientras el botón del editor cancelaba la consulta. La sesión física se conservó. [Registro](../build/qa-operations-019168/localdb.log) |
| Panel de operaciones compacto | `PASSED` en Windows | A 900 × 620 al 200 % en tema oscuro e inglés, las acciones y el resumen quedaron visibles. Se aplicaron los límites desde el diálogo y el progreso conservó la selección ordenada. [Vista](../build/qa-operations-019168/operations-compact.png) |
| Distribución | `PASSED` en Windows y `BUILD_VERIFIED` en Linux y macOS | Cinco paquetes exactos con 1.255 entradas del JAR probado. Pasaron el arranque de Windows, la actualización desde 0.19.167 y los SHA-256. [Registro](../build/qa-operations-019168/package-check.log) |

## 0.19.167 · DevOps por esquema en SQL Server

| Flujo | Resultado | Evidencia |
|---|---|---|
| Comparación desde la ventana principal | `PASSED` en LocalDB 17.0.4025.3 | Selector de esquema, pestañas independientes, tablas homónimas, claves foráneas entre esquemas, usuario efectivo, Git HEAD, archivos locales y SQL de verificación. [Prueba reproducible](../tests/com/nexodb/db/NativeSqlServerDevOpsScopeTest.java) · [Registro](../build/qa-devops-sqlserver-019167/localdb-devops.log) |
| Regresión y escritura de metadatos | `PASSED` en Windows | PostgreSQL 16.9 volvió a comparar 220 tablas tras cancelar una lectura bloqueada. La prueba de distribución verificó la recuperación después de liberar un archivo temporalmente bloqueado. [PostgreSQL](../build/qa-devops-sqlserver-019167/postgres-devops.log) · [Reintento](../build/qa-devops-sqlserver-019167/metadata-lock.log) |
| Distribución | `PASSED` en Windows y `BUILD_VERIFIED` en Linux y macOS | Cinco paquetes exactos con 1.254 entradas del JAR probado. Pasaron el instalador, el arranque Windows, la actualización desde 0.19.166 y los SHA-256. [Registro](../build/qa-devops-sqlserver-019167/package-check.log) |

El [verificador LocalDB](../tools/verify-localdb-diagram.ps1) ejecuta este escenario con `-Scenario DevOps`. Queda validarlo en SQL Server de servidor.

## 0.19.166 · Esquema PostgreSQL y concurrencia en DevOps

| Flujo | Resultado | Evidencia |
|---|---|---|
| Alcance de la comparación | `PASSED` en PostgreSQL 16.9 | La comparación distingue la base del esquema y mantiene separadas las tablas homónimas. El verificador SQL encuentra la tabla en el esquema revisado. La lectura auxiliar rechazó un rol distinto y conservó el resultado anterior. [Prueba nativa](../tests/com/nexodb/ui/NativePostgresDevOpsConcurrencyTest.java) |
| Bloqueo y reintento | `PASSED` en PostgreSQL 16.9 | Con 220 tablas y un bloqueo real del catálogo, una segunda sesión completó su consulta en 2 ms en esa ejecución local. Cancelar conservó el resultado anterior. El reintento leyó los objetos nuevos con un heap máximo configurado de 128 MiB. [Registro nativo](../build/qa-devops-postgres-019166/postgres-devops.log) |
| Distribución | `PASSED` en Windows y `BUILD_VERIFIED` en Linux y macOS | Los cinco paquetes coincidieron con las 1.252 entradas del JAR probado. La actualización desde 0.19.165, los SHA-256 y los 18 archivos rastreados por Git se verificaron después de reintentar la promoción por un bloqueo temporal de Windows. [Paquetes](../build/qa-devops-postgres-019166/package-check.log) |

El [verificador PostgreSQL](../tools/verify-postgres-diagram.py) ejecuta este flujo con `--scenario devops` en un clúster TLS desechable.

## 0.19.165 · Cancelación y actualización de Database DevOps

| Flujo | Resultado | Evidencia |
|---|---|---|
| Cancelar y repetir | `PASSED` con transporte JDBC simulado | La interfaz respondió durante el cierre lento de la conexión auxiliar. Se conservó el resultado anterior y, al terminar la limpieza, el reintento mostró un catálogo nuevo. [Registro](../build/qa-devops-cancellation-019165/cancellation.log) |
| Cerrar la pestaña | `PASSED` con transporte JDBC simulado | Cerrar la revisión canceló su lectura y conservó abierta la sesión principal. [Prueba](../tests/com/nexodb/ui/DevOpsCancellationTest.java) |
| Regresión visual | `PASSED` en Windows | Se conservaron el selector de cambios, el separador ajustable y los botones fijos del flujo de revisión al 200 %. [Registro gráfico](../build/qa-devops-cancellation-019165/graphical.log) |
| Distribución | `PASSED` en Windows y `BUILD_VERIFIED` en Linux y macOS | Los cinco paquetes contienen las mismas 1.252 entradas del JAR probado. Se comprobaron el instalador, la actualización desde 0.19.164, los SHA-256 y los nombres fijos en Git. [Batería](../build/qa-devops-cancellation-019165/suite.log) · [Paquetes](../build/qa-devops-cancellation-019165/package-check.log) |

## 0.19.164 · Database DevOps en ventanas compactas

| Flujo | Resultado | Evidencia |
|---|---|---|
| Ventana compacta | `PASSED` en Windows | Se accedió a las listas de cambios y a la pestaña **Tres vías** en 900 × 620 al 200 %. El separador conservó su nueva posición y los botones de migración, sandbox y resolución quedaron accesibles. [Prueba](../tests/com/nexodb/ui/DevOpsCompactWindowTest.java) · [Registro gráfico](../build/qa-devops-compact-019164/compact.log) |
| Carga del resultado | `PASSED` con catálogo sintético | La tabla de tres vías publicó las 2.000 diferencias en un solo evento y mantuvo la resolución elegida. El selector principal también emitió una sola actualización. [Ejecución gráfica](../build/qa-devops-compact-019164/graphical.log) |
| Distribución | `PASSED` en Windows y `BUILD_VERIFIED` en Linux y macOS | Los cinco paquetes contienen las mismas 1.250 entradas del JAR probado. Se verificaron el instalador, la actualización desde 0.19.163, los SHA-256 y los nombres fijos en Git. [Batería](../build/qa-devops-compact-019164/suite.log) · [Paquetes](../build/qa-devops-compact-019164/package-check.log) |

## 0.19.163 · Firmas de funciones SQL Server

| Flujo | Resultado | Evidencia |
|---|---|---|
| Catálogo y tipos | `PASSED` en SQL Server LocalDB 17.0.4025.3 | Se distinguieron dos funciones homónimas en bases distintas, se conservaron alias de tipo y longitudes, y se identificó el retorno de tabla. El catálogo del editor quedó intacto. [Registro](../build/qa-sqlserver-signatures-019163/localdb-routine.log) |
| Identidad y permisos | `PASSED` en LocalDB | La consulta auxiliar obtuvo la firma con el mismo usuario y rechazó la lectura tras cambiar el usuario efectivo. [Prueba](../tests/com/nexodb/db/NativeSqlServerRoutineSignatureTest.java) |
| Interfaz | `PASSED` en Windows | El menú del editor mostró el retorno de la función de otra base con tema oscuro, interfaz en inglés y escala al 200 %. Conservó la base activa del editor. [Prueba](../tests/com/nexodb/ui/NativeRoutineSignatureWindowTest.java) |
| Regresión de firmas | `PASSED` en PostgreSQL 16.9 | La prueba de firmas y contexto PostgreSQL siguió operativa con el mismo candidato. [Registro](../build/qa-sqlserver-signatures-019163/postgres-routine.log) |
| Regresión de diagramas | `PASSED` en LocalDB 17.0.4025.3 | La apertura desde el Explorador, la navegación entre esquemas y los cambios de claves foráneas se conservaron. [Registro](../build/qa-sqlserver-signatures-019163/localdb-diagram.log) |
| Distribución | `PASSED` en Windows y `BUILD_VERIFIED` en Linux y macOS | Los cinco paquetes contienen las mismas 1.251 entradas del JAR probado. Se comprobaron el instalador, la actualización desde 0.19.162, los SHA-256 y los nombres fijos rastreados por Git. [Batería](../build/qa-sqlserver-signatures-019163/suite.log) · [Paquetes](../build/qa-sqlserver-signatures-019163/package-check.log) |

El [verificador LocalDB](../tools/verify-localdb-diagram.ps1) acepta `-Scenario Routine -Scale 2` para repetir el ensayo con el controlador JDBC y el JAR elegidos. Usa una instancia temporal y la elimina al acabar.

## 0.19.162 · Firmas de funciones PostgreSQL

| Flujo | Resultado | Evidencia |
|---|---|---|
| Resolución de firmas | `PASSED` en PostgreSQL 16.9 | Se distinguieron dominios homónimos, arreglos y tipos de columnas, argumentos nombrados y opcionales, y llamadas sin argumentos. El caso de tipo desconocido y el cruce entre firmas fijas y variádicas quedaron como candidatos. [Registro nativo](../build/qa-postgres-signatures-019162/routine-release-candidate.log) |
| Contexto y efectos | `PASSED` en PostgreSQL 16.9 | La lectura respetó el orden de esquemas, rechazó una diferencia de rol y conservó en cero el contador de ejecuciones de la función de prueba. [Prueba](../tests/com/nexodb/db/NativePostgresRoutineSignatureTest.java) |
| Interfaz del editor | `PASSED` en Windows | Con tema oscuro, interfaz en inglés y escala al 200 %, el menú inspeccionó la sentencia bajo el cursor, mostró las firmas exactas o candidatas y actualizó el detalle al seleccionar otra fila. Una firma de 14 argumentos conservó el ancho de la ventana y mantuvo el texto completo disponible. [Prueba](../tests/com/nexodb/ui/NativeRoutineSignatureWindowTest.java) |
| Recorridos gráficos de escritorio | `PASSED` en Windows | Se probaron los diagramas, la barra del editor en ventanas estrechas, el cambio de idioma sin reconstruir el editor y la comparación limitada a las tablas marcadas. El mismo verificador queda preparado para Linux y macOS. [Registro](../build/qa-postgres-signatures-019162/graphical.log) |
| Regresión de modelado | `PASSED` con PostgreSQL 16.9 y SQL Server LocalDB 17.0.4025.3 | Se conservaron la edición, la navegación por esquemas y la revisión de cambios de claves foráneas. [PostgreSQL](../build/qa-postgres-signatures-019162/postgres-diagram-compact.log) · [LocalDB](../build/qa-postgres-signatures-019162/localdb.log) |
| Distribución | `PASSED` en Windows y `BUILD_VERIFIED` en Linux y macOS | Los cinco paquetes contienen las mismas 1.247 entradas del JAR probado. Se comprobaron la actualización Windows de 0.19.161 a 0.19.162, el instalador, los SHA-256 y los 18 archivos de escritorio rastreados por Git. [Batería](../build/qa-postgres-signatures-019162/suite-final.log) · [Paquetes y actualización](../build/qa-postgres-signatures-019162/package-check.log) |

Ejecuta el [laboratorio temporal de PostgreSQL](../tools/verify-postgres-diagram.py) con `--scenario routine --scale 2` para repetir los escenarios de catálogo y ventana con el JAR del candidato.

## 0.19.161 · Relaciones PostgreSQL entre esquemas

| Flujo | Resultado | Evidencia |
|---|---|---|
| Modelado y accesibilidad | `PASSED` con PostgreSQL 16.9 en Windows | Se abrió una relación de otro esquema, se distinguieron dos tablas con nombres que difieren por mayúsculas, se cambió el destino y se comprobó `CASCADE` sobre las filas. La acción de confirmación estuvo dentro del área visible al 200 %. [Registro gráfico](../build/qa-postgres-fk-019161/postgres-dpi-final.log) |
| Alcance y concurrencia | `PASSED` con PostgreSQL 16.9 | Abrir el borrador no modificó la base. El lote verificó el destino, rechazó una definición obsoleta y conservó el tiempo de espera. El diálogo rechazó aprobaciones tras recrear la restricción o cambiar el rol. Se verificaron la reversión y el bloqueo con otra sesión. [Registro gráfico](../build/qa-postgres-fk-019161/postgres-dpi-final.log) · [Prueba de integridad](../build/qa-postgres-fk-019161/postgres-guard-final.log) |
| Carga del selector | `MEASURED` en PostgreSQL 16.9 | 400 tablas y 24 columnas por tabla. En 20 muestras, p95 de 737,5 ms para el catálogo completo y 23,1 ms para listar tablas y leer las columnas de la elegida. [Medición](PERFORMANCE_BENCHMARKS.md#selector-de-relaciones-postgresql--019161) |
| Regresión SQL Server | `PASSED` con LocalDB 17.00.4025.3 | La edición, la navegación y los permisos de las claves compuestas siguieron operativos en tema oscuro. [Registro](../build/qa-postgres-fk-019161/localdb-verified.log) |
| Distribución | `PASSED` en Windows y `BUILD_VERIFIED` en Linux y macOS | Pasó la batería final. Los cinco paquetes contienen las mismas 1.240 entradas del JAR probado. Se comprobaron el instalador, los SHA-256, los nombres fijos en Git y la actualización local de Windows desde 0.19.160. [Batería](../build/qa-postgres-fk-019161/suite-final.log) · [Paquetes](../build/qa-postgres-fk-019161/package-check.log) |

El [verificador de PostgreSQL](../tools/verify-postgres-diagram.py) crea y elimina un clúster local temporal. Recibe los binarios mediante `--pg-bin`, el controlador con `--jdbc-driver` y el candidato con `--jar` y `--libraries`. Usa `--openssl` si OpenSSL no está en la ruta del sistema. `--scale 2` reproduce el escenario al 200 %. `--scenario guard` ejecuta las comprobaciones de integridad y `--scenario benchmark` repite la medición del selector.

## 0.19.160 · Edición visual de relaciones de SQL Server

| Flujo | Resultado | Evidencia |
|---|---|---|
| Integridad y bloqueo | `PASSED` en SQL Server LocalDB 17.00.4025.3 | La prueba rechazó datos huérfanos, cambios de catálogo y de definición, transacciones implícitas, y claves con opciones avanzadas. Una sesión rival bloqueó la tabla. AdisDB respetó los 150 ms de espera configurados y mantuvo la restricción. [Registro nativo](../build/qa-sqlserver-fk-019160/localdb-final-dark.log) |
| Permisos y auditoría | `PASSED` en LocalDB | Un usuario con visibilidad de catálogo no pudo editar. Funcionó con `ALTER` en el esquema hijo, `SELECT` sobre ambas tablas y `REFERENCES` en la tabla padre. Una aprobación previa quedó invalidada al cambiar el usuario. La bitácora registró estados bloqueado, fallido y aplicado. [Registro nativo](../build/qa-sqlserver-fk-019160/localdb-final-dark.log) |
| Diagrama y cambio de esquema | `PASSED` en tema claro y oscuro de Windows | Se revisó la asociación con `archive.items`, se cambió a la tabla homónima de `sales`, se comprobó el orden de la clave compuesta y se aplicaron `CASCADE` y `SET DEFAULT` en ensayos separados. [Claro](../build/qa-sqlserver-fk-019160/localdb-final-light.log) · [Oscuro](../build/qa-sqlserver-fk-019160/localdb-final-dark.log) |
| Regresión PostgreSQL | `PASSED` con PostgreSQL 16.9 | El diagrama conservó la navegación entre esquemas y la edición existente al confirmar o cancelar. [Registro](../build/qa-sqlserver-fk-019160/postgres-final.log) |
| Distribución | `PASSED` en Windows y `BUILD_VERIFIED` en Linux y macOS | Pasó la batería completa. Los cinco paquetes contienen las mismas 1.235 entradas del JAR probado. Se verificaron el instalador de Windows, los SHA-256 y la transición local de 0.19.159 a 0.19.160. [Batería](../build/qa-sqlserver-fk-019160/suite-final.log) · [Paquetes](../build/qa-sqlserver-fk-019160/package-check.log) |

Para repetir los recorridos, usa `tools/verify-localdb-diagram.ps1` con `-Jar` y `-JdbcDriver`. Añade `-Dark` para el tema oscuro.

## 0.19.159 · Esquemas de SQL Server en herramientas visuales

| Flujo | Resultado | Evidencia |
|---|---|---|
| Explorador y navegación | `PASSED` con SQL Server LocalDB 17.0.4025.3 en Windows | El diagrama abrió `sales` desde el Explorador. El menú por teclado abrió `archive.items` y mostró su columna exclusiva pese a que `sales.items` estaba en el lienzo. [Prueba desde el JAR](../build/qa-sqlserver-diagram-next/localdb-entrypoints-verified.log) |
| Constructor visual y borrador | `PASSED` con SQL Server LocalDB | El selector eligió `archive`. El SELECT generado recuperó la columna del esquema correcto. El editor exigió volver a la base elegida al intentar ejecutar el borrador desde `master`. [Prueba desde el JAR](../build/qa-sqlserver-diagram-next/localdb-entrypoints-verified.log) |
| Crear tabla y gestionar claves | `PASSED` con SQL Server LocalDB | El diseñador creó una tabla en `sales` y guardó la clave foránea confirmada con `NO ACTION`. El ensayo nativo rechazó el borrado durante una transacción abierta, conservó la clave homónima del otro esquema y restauró el catálogo de la sesión. [Prueba desde el JAR](../build/qa-sqlserver-diagram-next/localdb-entrypoints-verified.log) |
| Diseños guardados e idioma | `PASSED` desde el JAR | El ensayo recuperó la posición de los diagramas anteriores en el esquema elegido, rechazó un archivo vinculado a otro esquema y comprobó las etiquetas en inglés. [Prueba desde el JAR](../build/qa-sqlserver-diagram-next/localdb-entrypoints-verified.log) |
| Regresión de interfaz PostgreSQL | `PASSED` con PostgreSQL 16.9 en Windows | Se verificaron el esquema del editor, el esquema explícito del Explorador, la modificación confirmada y la navegación a la tabla referenciada de otro esquema. [Prueba desde el JAR](../build/qa-sqlserver-diagram-next/postgres-window-verified.log) |
| Distribución de escritorio | `PASSED` en Windows y `BUILD_VERIFIED` para Linux y macOS | La batería de Windows pasó antes de corregir el recurso de traducción. El JAR corregido pasó las pruebas dirigidas de LocalDB y PostgreSQL. Los cinco paquetes contienen las mismas 1.232 entradas de ese JAR. Se verificaron el instalador, los SHA-256 y la transición local de Windows desde 0.19.158. [Verificación de paquetes](../build/qa-sqlserver-diagram-next/package-check159-ready.log) · [Informe](../dist/publication-report.json) |

Para repetir LocalDB en Windows, usa [`tools/verify-localdb-diagram.ps1`](../tools/verify-localdb-diagram.ps1) con `-JdbcDriver` apuntando al JAR JDBC de Microsoft. El directorio del controlador debe contener su DLL de autenticación compatible. El script crea una instancia temporal con un marcador propio, compila el escenario contra el JAR indicado con `-Jar` y cierra la instancia al terminar.

## 0.19.158 · Navegación por relaciones en diagramas ER

| Flujo | Resultado | Evidencia |
|---|---|---|
| Seguir la columna referenciada | `PASSED` con H2 en Windows | Se abrió el menú por teclado y se añadió la tabla referenciada fuera del lienzo con la columna seleccionada. Se verificó desde el JAR de distribución. [Prueba de ventana](../build/qa-diagram-navigation-next/graphical-jar.log) |
| Abrir la tabla correcta entre esquemas | `PASSED` con PostgreSQL 16.9 en Windows | La ventana abrió `reports.items`, mostró su columna exclusiva y conservó la base activa ante `inventory.items` homónima en el lienzo. [Prueba nativa de interfaz](../build/qa-diagram-navigation-next/postgres-cross-schema-window.log) |
| Espera por bloqueo en PostgreSQL | `PASSED` con PostgreSQL 16.9 en Windows | Una segunda sesión mantuvo un bloqueo exclusivo. Se probaron una sesión sin límite y una con 150 ms. La edición devolvió el aviso, conservó la clave y restauró el parámetro y la transacción. [Prueba nativa del JAR](../build/qa-diagram-navigation-next/postgres-jar.log) |
| Distribución y actualización | `PASSED` en Windows · `PENDING` en Linux y macOS para la ejecución nativa de este corte | Se comprobaron SHA-256, arquitectura y 1.229 entradas por JAR. Pasaron el arranque del runtime y la actualización de Windows desde 0.19.157. [Verificación final](../build/qa-diagram-navigation-next/package-check.log) |

## 0.19.157 · Edición visual de claves foráneas PostgreSQL

| Flujo | Resultado | Evidencia |
|---|---|---|
| Reemplazar una clave compuesta | `PASSED` con PostgreSQL 16.9 en Windows | Aplicación con el mismo nombre y reversión ante filas huérfanas, con la restricción anterior y el estado de sesión conservados. Rechazo ante definición obsoleta, transacción abierta u opciones avanzadas. [Prueba nativa](../build/qa-postgres-fk-edit-next/postgres-edit.log) |
| Aprobar la definición | `PASSED` con PostgreSQL 16.9 | Rechazo tras cambiar el esquema y al reutilizar una aprobación. Se comprobó que el SQL revisado se aplica a la tabla prevista. [Prueba de revisión](../build/qa-postgres-fk-edit-next/postgres-edit.log) |
| Modificar por el diseñador | `PASSED` en Windows | El valor inicial es No. Cancelar conserva la relación. Confirmar cambia la acción referencial, conserva el nombre y actualiza el diagrama. El recorrido existente de H2 también pasó. [Ventana PostgreSQL](../build/qa-postgres-fk-edit-next/postgres-edit-ui.log) · [Regresión H2](../build/qa-postgres-fk-edit-next/h2-ui-regression.log) |
| JAR del candidato y ventanas | `PASSED` en Windows · `PENDING` en Linux y macOS | El JAR 0.19.157 pasó el reemplazo y la revisión contra PostgreSQL 16.9. El comando `python tools/verify-desktop.py --graphical-only` abrió el diseñador y el constructor visual en ambos temas y a 100 % y 200 %, y verificó la edición de tarjetas a 125 %. La matriz usa una pantalla virtual en Linux y ventanas del sistema en macOS. [Prueba del JAR](../build/qa-postgres-fk-edit-next/postgres-jar.log) · [Ventanas de Windows](../build/qa-postgres-fk-edit-next/graphics-windows.log) |
| Distribución y actualización | `PASSED` en Windows · `PENDING` para la ejecución nativa del candidato en Linux y macOS | Los cinco paquetes validaron su SHA-256 y sus 1.229 entradas frente al JAR probado. El paquete de Windows arrancó y la actualización local desde 0.19.156 pasó. [Verificación final](../build/qa-postgres-fk-edit-next/package-check.log) |

## 0.19.156 · Exportación ER en segundo plano

| Flujo | Resultado | Evidencia |
|---|---|---|
| Exportar durante la edición | `PASSED` con H2 2.4.240 en Windows | Se exportaron 500 y 5.000 tablas. Con 5.000 tablas y 2.500 relaciones, una ejecución preparó el trabajo en 37 ms y procesó 63 eventos de la interfaz antes de terminar el PNG. Se verificaron la posición de las tarjetas y líneas en un recorte, el JPG del área visible y el reemplazo de un PDF. [Pruebas dirigidas](../build/qa-export-019156/targeted.log) |
| Conservación del archivo anterior | `PASSED` | El ensayo provoca un fallo después de escribir un archivo temporal y una cancelación antes del reemplazo. En ambos casos, el destino conserva sus bytes originales y se elimina el temporal. [Pruebas dirigidas](../build/qa-export-019156/targeted.log) |
| Exportación desde el JAR de distribución | `PASSED` en Windows | Con 5.000 tablas y 2.500 relaciones, el JAR preparó el trabajo en 61 ms y la interfaz procesó 86 eventos durante la exportación. [Prueba del JAR](../build/qa-export-019156/jar-export.log) |
| Paquetes y actualización | `PASSED` en Windows · `PENDING` para ejecución nativa del candidato en Linux y macOS | El actualizador seleccionó los cinco paquetes y verificó su SHA-256. Se compararon 1.225 entradas por JAR, arrancó el paquete de Windows y se aplicó la transición desde 0.19.155. [Verificación final](../build/qa-export-019156/package-check.log) |

## 0.19.155 · Distribución de diagramas y catálogo PostgreSQL

| Flujo | Resultado | Evidencia |
|---|---|---|
| Distribución | `PASSED` | Con 500, 1.002 y 5.000 tarjetas de tamaños distintos, `DiagramLayoutTest` comprueba dimensiones, orden reproducible, extensión del lienzo y ausencia de solapamientos. [Prueba dirigida](../build/qa-model-019155/targeted.log) |
| Catálogo de relaciones y origen del esquema | `PASSED` con PostgreSQL 16.9 | Se reprodujo en el código anterior la asociación de columnas compuestas con una tabla de otro esquema. El catálogo nuevo conserva la correspondencia posicional, las acciones referenciales y el alcance de la selección. Se verificaron el esquema activo, el explícito y el rechazo de una base distinta. [Reproducción](../build/qa-foreign-key-catalog-next/baseline.log) · [Prueba nativa](../build/qa-model-019155/postgres-native.log) |
| Diseñador y constructor visual | `UI_VERIFIED` en Windows con H2 2.4.240 y PostgreSQL 16.9 | En H2 pasaron la edición reversible y los menús de columna. En una ventana con PostgreSQL desechable, `NativePostgresVisualToolsWindowTest` abrió el constructor desde el editor en `reports` y el diagrama desde el explorador en `inventory`. Comprobó que el catálogo del editor y el esquema activo de JDBC se conservaron. [Regresión H2](../build/qa-model-019155/targeted.log) · [Ventana PostgreSQL](../build/qa-model-019155/postgres-window.log) |
| Reapertura y exportación a escala | `UI_VERIFIED` sobre el JAR de 0.19.155 en Windows con H2 2.4.240 | El diagrama de 5.000 tablas conservó las 2.500 relaciones tras reabrirlo y generó una imagen de 4.118 × 2.913 píxeles. La reapertura atendió 91 eventos de prueba de la interfaz. El renderizado de una muestra tomó 5,8 s. [Ensayo](../build/qa-model-019155/large-diagram.log) |
| Batería y distribución | `PASSED` en Windows y `BUILD_VERIFIED` en cinco combinaciones de sistema y arquitectura | Pasaron la batería, el arranque del runtime Windows, la transición local 0.19.154 → 0.19.155, los SHA-256 y la comparación de las 1.215 entradas del JAR. [Batería](../build/qa-model-019155/publish.log) · [Verificación](../build/qa-model-019155/package-check.log) |

La prueba de ventana PostgreSQL recibe el puerto de loopback, la raíz del clúster temporal y el JAR de PgJDBC. Requiere un fixture `adisdb-pg128-*` con `data/PG_VERSION`, certificado de loopback `server.crt` y contraseña desechable en `ADISDB_NATIVE_QA_PASSWORD`. Comprueba el directorio real del servidor antes de crear objetos de prueba.

## 0.19.154 · Edición visual de diagramas

| Flujo | Resultado | Evidencia |
|---|---|---|
| Ajuste de la barra y exportación | `PASSED` | `DiagramToolbarTest` comprueba los temas claro y oscuro a 100, 125, 150 y 200 % entre 710 y 1.430 px. En Windows abre el menú de exportación en una ventana real. [Pruebas dirigidas](../build/qa-diagram-019154/targeted.log) |
| Movimiento, tamaño y color | `UI_VERIFIED` en Windows | `DiagramCardSizingTest` mueve la tarjeta por teclado, cambia el tamaño con el ratón, deshace y rehace en orden y comprueba el reinicio del historial al abrir otro diagrama. Usa un esquema H2 desechable. [Pruebas dirigidas](../build/qa-diagram-019154/targeted.log) |
| Columnas, relaciones y contexto | `UI_VERIFIED` en Windows | Tras añadir una columna y actualizar el catálogo, el diagrama conserva la tarjeta y muestra su tipo, calcula el punto de conexión desde la fila restaurada y abre sus opciones con Mayús + F10. [Pruebas dirigidas](../build/qa-diagram-019154/targeted.log) |
| Reapertura y exportación a escala | `UI_VERIFIED` en Windows con H2 2.4.240 | Pasaron 500, 1.002 y 5.000 tablas. El caso de 5.000 conservó 2.500 claves y procesó 99 pulsos de la interfaz al reabrir. La reapertura tomó 19,5 s y el renderizado para exportar tomó 8,1 s. Son observaciones de una ejecución por tamaño. [Ensayo](../build/qa-diagram-019154/diagram-scale.log) |
| Batería y distribución | `PASSED` en Windows y `BUILD_VERIFIED` en cinco combinaciones de sistema y arquitectura | Pasaron la batería completa, el arranque del runtime Windows, la transición local 0.19.153 → 0.19.154, los SHA-256 y la comparación de las 1.215 entradas del JAR. Git rastrea los 18 archivos de distribución. [Batería](../build/qa-diagram-019154/publish.log) · [Verificación](../build/qa-diagram-019154/package-check.log) |

## 0.19.153 · Disparadores SQLite y ensayos de restauración

| Flujo | Resultado | Evidencia |
|---|---|---|
| Disparadores de tabla y vista | `REAL_ENGINE_VERIFIED` en SQLite JDBC 3.51.0.0 | Se reprodujo la pérdida de disparadores en 0.19.152. El respaldo nuevo restaura `AFTER INSERT` e `INSTEAD OF INSERT`, conserva las filas de auditoría existentes y registra nuevas filas al escribir en la vista restaurada. [Fallo anterior](../build/qa-sqlite-trigger-next/baseline.log) · [Pruebas dirigidas](../build/qa-backup-019153/targeted.log) |
| Ensayo desde la CLI | `PASSED` en H2 2.4.240 y SQLite JDBC 3.51.0.0 | El respaldo íntegro se restaura y compara el total de filas. Se probó el rechazo de SQL alterado, conteo incorrecto, sentencias ajenas al respaldo y una fila huérfana en SQLite. La salida omite los datos y la URL de conexión. [Prueba sobre el JAR](../build/qa-backup-019153/cli-foreign-keys.log) · [Salida de `java -jar`](../build/qa-backup-019153/cli-smoke/result.json) |
| Batería y distribución | `PASSED` en Windows y `BUILD_VERIFIED` en cinco combinaciones de sistema y arquitectura | La batería pasó en serie después de un fallo de foco al superponer pruebas gráficas. Pasaron el arranque del runtime Windows, la transición 0.19.152 → 0.19.153, los SHA-256 y la comparación de las 1.209 entradas del JAR de los cinco paquetes del actualizador. [Batería](../build/qa-backup-019153/publish.log) · [Verificación](../build/qa-backup-019153/package-check.log) |

## 0.19.152 · Integridad al restaurar H2

| Escenario | Resultado | Evidencia |
|---|---|---|
| Claves y restricciones | `REAL_ENGINE_VERIFIED` en H2 2.4.240 | `H2BackupRelationshipsTest` restaura una clave compuesta y otra que referencia una restricción única en un esquema de nombre distinto. Comprueba semántica de nulos, datos huérfanos y cascadas. [Fallo reproducido en 0.19.151](../build/qa-backup-relations-next/baseline.log) · [Prueba dirigida](../build/qa-backup-019152/targeted.log) |
| Reemplazo con dependencias | `REAL_ENGINE_VERIFIED` en H2 2.4.240 | Un vínculo externo bloquea el reemplazo del grupo y las tablas y filas siguen presentes. Al quitar esa referencia en el laboratorio, se restaura el grupo y se recupera la relación cíclica. |
| Respaldo lógico y CLI | `PASSED` | Pasaron `PortableBackupServiceTest` y `BackupCliTest` con H2 y SQLite desechables. La batería de escritorio incorpora la prueba de relaciones H2. [Pruebas dirigidas](../build/qa-backup-019152/targeted.log) |
| Distribución del candidato | `PASSED` en Windows y `BUILD_VERIFIED` en cinco combinaciones de sistema y arquitectura | Pasaron las 1.204 entradas del JAR, los SHA-256, la selección por plataforma, el arranque con Java incluido en Windows y la transición local 0.19.151 → 0.19.152. [Paquetes](../dist/publication-report.json) · [Registro](../build/qa-backup-019152/package-check.log) |

## 0.19.151 · Diagramas ER extensos

| Escenario | Resultado | Evidencia |
|---|---|---|
| Reapertura de un diagrama extenso | `UI_VERIFIED` en Windows | `LargeDiagramRestoreTest` guarda y vuelve a abrir un diagrama de H2 2.4.240 con 1.002 tablas y 501 claves foráneas. Comprueba las propiedades completas, las coordenadas más allá de 20.000, una sola carga de relaciones y eventos de la interfaz durante la apertura. [Reproducción del fallo en 0.19.150](../build/qa-modeling-next/baseline.log) · [Prueba sobre el JAR de 0.19.151](../build/qa-modeling-019151/exports.log) |
| Archivo malformado y navegación | `UI_VERIFIED` en Windows | `DiagramCardSizingTest` rechaza una coordenada malformada sin perder el diagrama abierto y pulsa Enter para localizar una tarjeta lejana. Se comprueba que la tarjeta mantiene sus coordenadas y aparece en el área visible. [Registro de la batería](../build/qa-modeling-019151/publish.log) |
| Exportación de la zona visible | `UI_VERIFIED` en Windows | Con la tabla `ER_1001` visible se generó una imagen de 1187 × 683 que contiene la tarjeta. Se abrieron los PNG/JPG generados y se comprobó el PDF de una página y el límite de 12 millones de píxeles para la imagen del diagrama completo. [Captura](../build/qa-modeling-019151/diagrama.png) · [Registro](../build/qa-modeling-019151/exports.log) |
| Distribución del candidato | `PASSED` en Windows y `BUILD_VERIFIED` en cinco combinaciones de sistema y arquitectura | Los cinco paquetes del actualizador contienen las mismas 1.203 entradas del JAR probado. Pasaron SHA-256, selección por plataforma, arranque con el Java incluido en Windows y transición local desde 0.19.150. [Registro](../build/qa-modeling-019151/package-check.log) · [Paquetes](../dist/publication-report.json) |

## 0.19.150 · Consultas en ventanas compactas

| Escenario | Resultado | Evidencia |
|---|---|---|
| Adaptación del área de consultas | `PASSED` en Windows | `AppearanceTest` verifica el cambio entre 630 y 1600 píxeles, los controles completos, el tema mixto y la traducción en vivo en español e inglés. Comprueba la escala efectiva de FlatLaf al 100 %, 125 %, 150 % y 200 %. `verify-desktop.py` ejecuta la misma prueba de componentes en la matriz de escritorio. [Registro local](../build/qa-workbench-019150/appearance-verified.log) |
| Menús, paginación y filas visibles | `UI_VERIFIED` en Windows | Cuatro ventanas con H2 desechable a 1024, 1080, 1360 y 1500 píxeles. Pasaron los menús, el acceso a Expandir resultados, las acciones y la paginación. La cuadrícula mostró al menos dos filas en los cuatro casos, con escalado efectivo de hasta 150 %. [Registro gráfico](../build/qa-workbench-019150/graphical-final.log) |
| Distribución del candidato | `PASSED` en Windows y `BUILD_VERIFIED` en cinco combinaciones de sistema y arquitectura | Pasaron la batería completa y la selección de instalador por plataforma mediante el manifiesto. Coinciden los SHA-256 y las 1 201 entradas del JAR en los cinco paquetes del actualizador. Arrancó el ZIP de Windows con su Java incluido y se ensayó la transición local 0.19.149 → 0.19.150. [Registro](../build/qa-workbench-019150/package-check.log) · [Paquetes](../dist/publication-report.json) |

## 0.19.149 · Espacio de trabajo

| Escenario | Resultado | Evidencia |
|---|---|---|
| Tema independiente del editor | `PASSED` | `AppearanceTest` verifica que el editor repinta la sintaxis con contraste al cambiar de tema, conserva el texto y la selección, guarda la preferencia y deja el menú Más acciones accesible por teclado. [Registro](../build/qa-workbench-019149/appearance-final.log) |
| Consultas en el escritorio | `UI_VERIFIED` en Windows | Con H2 desechable se abrió el explorador, se ejecutó una consulta y se expandieron los resultados desde Más acciones. Se verificaron el filtro, las acciones y la paginación con ventanas de 1024, 1220 y 1440 píxeles y con temas claro, oscuro y mixto. [Registro gráfico](../build/qa-workbench-019149/graphical-verified.log) |
| Batería, paquetes y actualizador | `PASSED` en Windows y `BUILD_VERIFIED` en cinco combinaciones | Pasó `publish.ps1 -DesktopOnly`. Coinciden los SHA-256 y las 1 200 entradas del JAR en los cinco paquetes del actualizador. Se verificó el instalador, arrancó el ZIP con su Java incluido y pasó la transición 0.19.148 → 0.19.149 en una carpeta temporal. Quedan los ensayos gráficos y de arranque de esta revisión en Linux y macOS. [Registro](../build/qa-workbench-019149/package-check.log) · [Informe de paquetes](../dist/publication-report.json) |

## 0.19.148 · Respaldo y verificación por CLI

| Escenario | Resultado | Evidencia |
|---|---|---|
| Crear y verificar | `PASSED` en H2 y SQLite | `BackupCliTest` usa perfiles aislados, una carpeta nueva y el manifiesto de integridad. Un cambio en el SQL devuelve código 1 y repetir la orden conserva el archivo original. |
| Restaurar | `PASSED` en H2 y SQLite | El importador recuperó texto Unicode, binarios y los datos exactos. El destino rechazó una inserción que violaba `CHECK`. |
| Alcance y privacidad | `PASSED` | El contexto inválido no publica archivos y la salida JSON de creación omite los valores de las filas y la URL JDBC. [Registro](../build/qa-backup-cli-019148/backup-cli.log) |
| Respaldo y restauración en PostgreSQL 16.9 | `REAL_ENGINE_VERIFIED` | PgJDBC 42.7.14 sobre TLS local. Se comprobó el SHA-256 y se restauraron dos tablas con una clave foránea. El destino conservó el texto Unicode y rechazó una referencia huérfana. [Registro nativo](../build/qa-backup-cli-019148/postgres-backup-cli.log) |
| Respaldo y restauración en MariaDB 10.4.32 | `REAL_ENGINE_VERIFIED` | Se verificó el SQL de la CLI con MariaDB Connector/J 4.0.0 y se restauró en otra base de la instancia desechable. Se conservaron dos filas, el texto Unicode y la clave foránea. [Registro nativo](../build/qa-backup-cli-019148/mariadb-backup-cli-retry.log) |
| Permisos efectivos en PostgreSQL 16.9 | `REAL_ENGINE_VERIFIED` | Con permiso `SELECT` sobre una sola tabla del alcance, el servidor devolvió `42501` y la CLI dejó la carpeta de salida sin crear. Al conceder lectura a la segunda tabla, el mismo rol pudo completar el respaldo. La restauración se ensayó por separado en una base desechable. [Registro por permisos](../build/qa-backup-cli-019148/postgres-permissions.log) |
| Pérdida de conexión durante el respaldo | `REAL_ENGINE_VERIFIED` en PostgreSQL 16.9 | Se cortó la sesión dedicada mientras esperaba un bloqueo de lectura de la tabla. La CLI devolvió código 1 con SQLSTATE `08007`, dejó la carpeta de salida sin crear y retiró los temporales. [Registro de desconexión](../build/qa-backup-cli-019148/postgres-disconnect-verified.log) |

Esta matriz separa el estado de implementación del nivel de evidencia. Una compilación correcta no se considera una prueba de motor real ni una verificación gráfica.

**Corte del 6 de diciembre de 2026.** El candidato local es 0.19.147, con base `3623093`. [Cierre de la entrega](CIERRE-ENTREGA-0.19.147.md) · [Estado de implementación](../IMPLEMENTATION_STATUS.md)

| Escenario reciente | Resultado observado | Entorno y evidencia | Alcance pendiente |
|---|---|---|---|
| Copia múltiple con deriva de definición · 0.19.147 | `PASSED` en H2 y `REAL_ENGINE_VERIFIED` en MariaDB 10.4.32 | `TableCopyStagingTest` comprueba cambios de columnas en ambas bases, clave foránea compuesta, repetición sin pisar filas previas e incorporación de dependencias faltantes. [Registro MariaDB](../build/qa-closure-019147/mariadb-copy-native.log) | Deriva concurrente y permisos limitados en otros motores. |
| Reemplazo, restauración y promoción · 0.19.147 | `REAL_ENGINE_VERIFIED` | PostgreSQL 16.9, JDBC 42.7.14, clúster desechable con TLS. Bloqueo de reemplazo y conservación del original, respaldo y restauración, permisos de cuadrícula, reconexión, aserción de promoción y conexión fijada. [Copia](../build/qa-closure-019147/postgres-copy-native.log) · [Restauración y promoción](../build/qa-closure-019147/postgres-restore-native.log) | Repetir la promoción en staging externo de prueba con roles efectivos. |
| Pérdida abrupta de proceso · 0.19.147 | `REAL_ENGINE_VERIFIED` en SQL Server LocalDB 17.0.4025.3 | JDBC 13.2.1.0. El ejecutor terminó tras confirmar 250 filas. Otra sesión recuperó 352 y validó 301 relaciones. [Registro LocalDB](../build/qa-closure-019147/localdb-native.log) | Ejecutar con SQL Server de servidor y Oracle sobre esta misma revisión. |
| MySQL · 0.19.147 | `REAL_ENGINE_VERIFIED` en MySQL Community 8.4.13 | Connector/J 26.10.0 incluido. Recuperación con 250 filas confirmadas, 352 reanudadas y 301 relaciones. También pasó la copia múltiple, `DATETIME(6)`, `ON UPDATE`, valores nulos y fechas cero. [Registro MySQL](../build/qa-closure-019147/mysql-native-final.log) | Repetir el mismo caso en el proveedor Docker de CI. |
| Recorrido gráfico de copia · 0.19.147 | `PASSED` en Windows | Se marcaron tablas, se revisaron dependencias y se confirmó la copia en H2. La tabla sin marcar quedó fuera del destino. [Registro gráfico](../build/qa-closure-019147/window-batch-final.log) | Sesión gráfica en Linux y macOS. |
| Paquetes y transición Windows · 0.19.147 | `BUILD_VERIFIED` en seis paquetes | La batería de Windows pasó. El actualizador ensayó la transición 0.19.146 → 0.19.147 con los ZIP reales en una carpeta temporal y confirmó el marcador interno y la limpieza. [Paquetes](../dist/publication-report.json) · [Transición](../build/qa-closure-019147/windows-transition.log) | Instalación interactiva restringida y arranque nativo de 0.19.147 en Linux y macOS. |
| Actualizador administrado · 0.19.147 | `PASSED` con claves de prueba | `UpdateServiceTest` confirma firma, caducidad, canal, alteración, repetición y rollback. La prueba de reemplazo Windows simula un relanzamiento fallido y restaura la versión anterior. [Mecanismo de firma](signing.md#autenticidad-del-manifiesto) | Raíz pública, rotación por roles, firma de paquetes e instalación interactiva con usuario restringido. |
| Reanudación Oracle Free y SQL Server de servidor · 0.19.145 | `PASSED` en CI | Oracle recuperó 602 filas y validó la FK compuesta. SQL Server 16.00.4145 conservó 250 filas y reanudó 352 tras cerrar el proceso. [Matriz 0.19.145](https://github.com/alexo8ec/IDE_Bases/actions/runs/47721670852) | Repetir sobre el candidato 0.19.147. |
| Matriz publicada · 0.19.146 | Cinco arranques de escritorio y cuatro laboratorios pasaron. MySQL falló y GitHub omitió la promoción. | El cliente recibido desde `main/dist` identifica 0.19.146. La descarga automática del JDBC provocó el fallo del laboratorio. [Matriz 0.19.146](https://github.com/alexo8ec/IDE_Bases/actions/runs/47725573766) | Confirmar que el laboratorio MySQL usa el JAR incluido y que la nueva matriz permite promover el candidato. |

| Escenario | Resultado | Evidencia | Alcance pendiente |
|---|---|---|---|
| Cinco combinaciones de escritorio | `PASSED` en CI | Windows x64, Linux x64 y ARM64, macOS Intel y Apple Silicon arrancaron el candidato 0.19.138 y aprobaron las regresiones de actualización, reconexión y respaldo. [Matriz remota](https://github.com/alexo8ec/IDE_Bases/actions/runs/47692548566) | Ensayar instalación interactiva con cuenta restringida. |
| 0.19.138 · Reanudación de migraciones relacionadas | `PASSED` en H2 | `RelatedTransferCheckpointTest` simula la pérdida de respuesta tras un commit de 250 filas. Una sesión nueva reconcilia el destino, repone una fila eliminada y termina la copia con las claves foráneas conservadas. | Probar interrupción entre PostgreSQL y MySQL/MariaDB e integrar al programador. |
| 0.19.139 · Reanudación del programador | `PASSED` en H2, `REAL_ENGINE_VERIFIED` en PostgreSQL 16.9 y MariaDB 12.3.3 | `ScheduledMigrationTest` conserva las 301 filas padre y pausa la tarea tras un fallo de la tabla hija. Tras reabrir y aprobar, recupera las 301 filas hijas y conserva el registro. El laboratorio nativo repite el flujo programado PostgreSQL → MariaDB y la interrupción manual en ambas direcciones. Registros locales `build/qa-fase4-019139-tests.log` y `build/qa-fase4-019139/native-scheduled.log`. | MySQL nativo, interrupción del proceso en ambos motores y cargas grandes concurrentes. |
| 0.19.140 · Reanudación y concurrencia | `REAL_ENGINE_VERIFIED` en PostgreSQL 16.9 y MySQL Community 8.4.13 | JDBC PostgreSQL 42.7.14 y Connector/J 26.10.0. Reanudación en ambas direcciones, pausa y reanudación del programador, y ensayo de 50 002 filas con edición, borrado e inserción desde otra sesión. La reanudación repuso la clave borrada y conservó las otras escrituras. 25 001 relaciones válidas y 179 s para el ciclo de carga. Registro local `build/qa-fase4-concurrencia/mysql-019140.log`. | Cargas mayores, latencia, pérdida abrupta del proceso y cobertura de otros motores. |
| 0.19.140 · Registro de avance anterior | `PASSED` en H2 | `RelatedTransferCheckpointTest` conserva el conteo tras una eliminación concurrente y al abrir un registro anterior marcado `COMPLETE` con filas faltantes. Registro local `build/qa-fase4-concurrencia/regression-final.log`. | Evaluar registros bajo fallos de almacenamiento durante la escritura. |
| 0.19.141 · Reanudación con clave compuesta | `REAL_ENGINE_VERIFIED` en SQLite 3.51.0 y SQL Server LocalDB 17.0.4025.3 | `SandboxProvidersTest` interrumpe después de 250 filas, rechaza una referencia sin padre y completa 602 filas en sesiones nuevas. SQLite rechaza trabajar sobre el mismo archivo. SQL Server conserva la identidad y rechaza las claves foráneas deshabilitadas. La prueba inversa SQL Server → SQLite repone 352 filas y verifica 602 en total. Registro local `build/qa-checkpoints-019141/localdb-bidirectional.log`. | Ensayar pérdida abrupta del proceso y el proveedor SQL Server de Docker. |
| 0.19.141 · Reanudación Oracle | `CI_PENDING` | Se añadió al laboratorio Oracle de `SandboxProvidersTest` el caso con origen SQLite, identidad `BY DEFAULT`, rechazo de una clave foránea deshabilitada y clave compuesta. | Ejecutar el caso en Oracle Free 23.5 con Docker Linux. |
| 0.19.142 · Búsquedas agrupadas con latencia | `REAL_ENGINE_VERIFIED` en PostgreSQL 16.9 | JDBC 42.7.14 y base temporal local. Se verificaron 7 002 filas, 3 501 relaciones compuestas, una fila distinta y una adicional. Con 1 ms de espera añadida por consulta, se redujeron las búsquedas de 14 004 a 284 y el tiempo del ensayo de 31,5 a 3,5 s. Registros locales `build/qa-fase4-019142/postgres-baseline.log` y `build/qa-fase4-019142/postgres-candidate.log`. | Medir distribuciones de latencia, mayor volumen y escrituras concurrentes. |
| 0.19.142 · Cierre abrupto durante una migración programada | `PASSED` en H2 y `REAL_ENGINE_VERIFIED` en PostgreSQL 16.9 | `ScheduledTaskProcessLockTest` termina el proceso tras confirmar 250 filas de la tabla padre y antes de actualizar el registro. El reinicio exige revisar la tarea, incorpora las 352 filas restantes y confirma las 301 relaciones por clave compuesta. PostgreSQL recuperó 1 252 filas y verificó 751 relaciones en el mismo escenario. Registro local `build/qa-fase4-019142/postgres-crash.log`. | Repetir en MySQL, SQL Server y otros servidores. |
| 0.19.142 · Regresión en destinos con búsqueda individual | `REAL_ENGINE_VERIFIED` en SQLite 3.51.0 y SQL Server LocalDB 17.0.4025.3 | SQLite ↔ LocalDB con JDBC 13.2.1.0. La copia reanudada verificó 602 filas por ruta, conservó la clave compuesta y recuperó 352 filas en la vuelta a SQLite. Registro local `build/qa-fase4-019142/localdb-regression.log`. | Repetir en SQL Server de Docker y Oracle Free. |
| 0.19.142 · Arranque en Linux y macOS y reanudación en SQL Server | `PASSED` en CI | Ubuntu x64 y ARM64, macOS Intel y Apple Silicon, Windows y el laboratorio SQL Server de servidor completaron sus verificaciones. Oracle Free falló con `ORA-08177`. [Matriz de CI](https://github.com/alexo8ec/IDE_Bases/actions/runs/47710100407) | Repetir Oracle con el nuevo bloqueo por lote. |
| 0.19.143 · Cierre abrupto después de confirmar un lote | `REAL_ENGINE_VERIFIED` en MySQL Community 8.4.13 y SQL Server LocalDB 17.0.4025.3 | El hijo terminó después de confirmar 250 filas. El registro conservó el lote pendiente de confirmación. La reanudación recuperó 352 filas y verificó 301 relaciones compuestas. Registros locales `build/qa-three-priorities/mysql-crash-verified.log` y `build/qa-three-priorities/localdb-crash.log`. | Ejecutar el mismo caso en SQL Server de servidor. |
| 0.19.143 · Receta de comparación y símbolos de proyecto | `PASSED` en H2 y archivos SQL temporales | `ComparisonAndSymbolsTest` compara una tabla y un SELECT con distinta clave, muestra una diferencia por columna, reabre la tarea, ejecuta la CLI con perfiles aislados, comprueba la redacción y descarta una vista previa obsoleta. El diálogo de Windows comparó dos tablas con nombres y columnas distintos y mostró ambos valores de la diferencia. | Ampliar la comparación a más tipos y comprobar la interacción gráfica en los tres sistemas. |
| 0.19.143 · Firmas de funciones | `REAL_ENGINE_VERIFIED` en PostgreSQL 16.9 | Se probaron dos sobrecargas. El editor distingue argumentos enteros, conversiones BIGINT y columnas de catálogo. NULL queda sin resolución exacta. PostgreSQL rechazó con SQLSTATE 25006 una función que intentaba insertar durante una comparación. Registro local `build/qa-three-priorities/postgres-readonly.log`. | Repetir muestras por driver y dialecto. |
| 0.19.144 · Revisión y reemplazo de una tabla | `PASSED` en H2 y `REAL_ENGINE_VERIFIED` en PostgreSQL 16.9 | `TableCopyStagingTest` comprueba el nombre del destino, el uso único de la aprobación y los cambios de definición, transacción y destino. En PostgreSQL con JDBC 42.7.14, un bloqueo externo y una vista dependiente hicieron fallar el reemplazo sin perder la tabla original ni dejar tablas provisionales. Otro perfil del mismo servidor tampoco pudo copiar sobre la tabla de origen. El reintento con revisión nueva reemplazó una tabla con nombre de 63 caracteres. Registro local `build/qa-copy-review-019144/postgres-final.log`. | Reemplazo con permisos limitados, DDL concurrente y pérdida de sesión en los demás motores. |
| 0.19.144 · Confirmación de copia en el escritorio | `UI_VERIFIED` en Windows | Con dos tablas H2 desechables, el diálogo mostró la política de compatibilidad y el modo efectivo. La confirmación permaneció deshabilitada para un nombre distinto. Al confirmar el nombre calificado se reemplazó la fila anterior. Registro local `build/qa-copy-review-019144/window-copy.log`. | Interacción gráfica en Linux y macOS. |
| 0.19.144 · Reanudación tras cierre abrupto | `REAL_ENGINE_VERIFIED` en SQL Server LocalDB 17.0.4025.3 | JDBC 13.2.1.0 y una instancia con archivos temporales propios. Se conservaron 250 filas, se recuperaron 352 y se verificaron 301 claves foráneas compuestas. Registro local `build/qa-copy-review-019144/localdb-isolated.log`. | Cierre abrupto en SQL Server de servidor y reanudación en Oracle Free. |
| 0.19.144 · Batería y paquetes de escritorio | `PASSED` en Windows y `BUILD_VERIFIED` para los otros sistemas | `publish.ps1 -DesktopOnly` completó la batería en Windows, comprobó los SHA-256 y validó los formatos y arquitecturas. El ZIP estable arrancó con Java incluido y contiene las mismas 1 189 entradas del JAR probado. Registro local `build/qa-copy-review-019144/candidate.log`. | Arranque nativo de 0.19.144 en Linux y macOS. |
| 0.19.145 · Selección múltiple y tablas existentes | `PASSED` en H2 y `REAL_ENGINE_VERIFIED` en MariaDB 10.4.32 | `TableCopyStagingTest` verificó dos tablas seleccionadas, clave foránea compuesta, repetición sin duplicados, reversión ante un CHECK y la creación de un padre que faltaba para una hija existente. MariaDB comprobó también la conservación de `updated_at ON UPDATE`. Registros locales `build/qa-batch-copy-019145/h2-019145.log` y `build/qa-batch-copy-019145/mariadb-019145.log`. | Ensayar esta ruta en MySQL Community y en otros motores de servidor. |
| 0.19.145 · Selector de tablas y revisión gráfica | `UI_VERIFIED` en Windows | Una ventana real aceptó dos de tres casillas. La revisión mostró las tablas seleccionadas y su padre existente. La comprobación del destino confirmó que la tabla sin marcar no se copió. Registro local `build/qa-batch-copy-019145/window-019145.log`. | Probar el flujo gráfico en Linux y macOS. |
| 0.19.146 · Temas del área de trabajo | `PASSED` en prueba de componentes y `UI_VERIFIED` en Windows | `AppearanceTest` mide el contraste mínimo de 4,5:1 de la sintaxis, comprueba el fondo pintado de Ejecutar en reposo y con puntero y verifica que el cambio de tema conserva el SQL. `ButtonContrastTest` mide texto de botones, encabezados y selección. Las vistas del escritorio muestran una consulta H2 desechable en cada tema y verifican el desplazamiento hasta la última acción de la barra. | Revisión gráfica de esta versión en Linux y macOS. |
| Entrega local 0.19.135 · actualización de escritorio | `PASSED` en Windows y `BUILD_VERIFIED` en cinco plataformas | `test.ps1` completó las pruebas con Java 17. `verify-platforms.py` comprobó la arquitectura, el contenido y el JAR común. El ZIP estable arrancó en Windows con Java incluido. La verificación de `dist` comprobó los hashes y los tamaños, y Git detectó 18 archivos modificados por nombres fijos. Registros `build/qa-019135-tests-final.log`, `build/qa-019135-packages.log` y `build/qa-019135-desktop.log`. | Arranque nativo del candidato en Linux y macOS, publicación remota y firmas en la etapa final. |
| Administrador de usuarios · sesión y privilegios | `PASSED` en H2 y `REAL_ENGINE_VERIFIED` en MariaDB 12.3.3 | `UserAdministrationTest` cubre confirmación de un solo uso, esquema, transacción, modo de solo lectura, lote parcial y auditoría privada. En un laboratorio Windows con JDBC 4.0.0 se creó una cuenta, se concedió `SELECT`, el servidor rechazó que esa cuenta se eliminara y se terminó el ensayo eliminándola con la cuenta administradora. También se rechazó una revisión al cambiar de base. | Repetir con permisos efectivos en MySQL, PostgreSQL, SQL Server y Oracle y simular la pérdida de respuesta durante DDL de administración. |
| Explorador y editor · objetos almacenados | `REAL_ENGINE_VERIFIED` en MySQL Community 8.4.13 y MariaDB 12.3.3; `SQL_VERIFIED` en SQL Server LocalDB 17.0.4025.3 | `StoredObjectServiceTest` en Windows con Connector/J 26.10.0 y MariaDB Connector/J 4.0.0. Verificó aprobación de un solo uso, cambio de definición por otra sesión, transacción, editar vista y procedimiento, renombrar, eliminar y auditoría. Un rol con `SELECT` y `SHOW VIEW` recibió 1142 al intentar eliminar y conservó el objeto. En LocalDB, `sqlcmd` comprobó que la lectura, el renombrado y la eliminación apuntan a la base correcta ante una vista homónima. | Ejecutar el flujo completo desde AdisDB por JDBC en SQL Server y extender la matriz de tipos de objetos y permisos. |
| Batería del candidato de objetos almacenados | `PASSED` en Windows con Java 17 | `test.ps1` terminó con código 0 en el segundo intento. El primero agotó la espera al abrir el menú de relaciones de `ForeignKeyDesignerTest`. El candidato y el JAR de la batería tienen 1 134 archivos internos idénticos. Registro local en `build/qa-objetos-final-019134-tests.log`. | Validación gráfica del candidato en Linux y macOS. |
| Explorador · mantenimiento individual | `PASSED` en H2 y `REAL_ENGINE_VERIFIED` en PostgreSQL 16.9 | Confirmación exacta, uso único, aislamiento de una tabla homónima y rechazo de la revisión previa a la reconexión. PostgreSQL devuelve 42501 a un rol sin permiso de escritura y conserva los datos. `DialogPositionTest` pasa en Windows. | Probar los comandos individuales en los demás motores y con más perfiles de permisos. |
| Mantenimiento · confirmación incierta | `PASSED` en H2 | Se ejecutó el commit en H2 y se simuló la pérdida de su respuesta. Otra conexión vio el cambio confirmado. El servicio informó un resultado incierto y mantuvo Auto-commit sin reactivar. | Simular el corte durante DDL y commit en motores nativos adicionales. |
| Línea base de catálogo y transferencia | `REAL_ENGINE_VERIFIED` en PostgreSQL 16.9 | `NativePostgresPerformanceProbe` verifica el contenido en cada una de 20 repeticiones de cada escenario y registra p50, p95 y heap muestreado. [Resultados](PERFORMANCE_BENCHMARKS.md) | Establecer regresiones entre builds y ampliar motores y tamaños. |
| Comparación · límite e informe | `PASSED` en H2 y Windows | `AdvancedDataCompareTest` prueba el mapeo, el recorrido de 25 005 filas, claves desfasadas, salida vacía de SQL cuando solo hay tablas parciales e inclusión de SQL de una tabla completa. El HTML conserva el estado y omite las claves y los datos de fila. `ComparisonWindowTest` comprueba la selección de objetos. | Repetir en motores nativos con distintos ordenamientos y probar informes programados. |
| Copia MySQL y MariaDB · columnas temporales | `REAL_ENGINE_VERIFIED` | `TableCopyStagingTest` en MySQL Community 8.4.13 con Connector/J 26.10.0 y MariaDB 12.3.3 con JDBC 4.0.0. Verifica `DATETIME(6)`, microsegundos, `TIMESTAMP(6) NULL`, ejecución de `ON UPDATE`, un `TIMESTAMP` con zona de sesión `+05:00` y una fecha cero con modo estricto en la sesión de trabajo. Usa dos esquemas desechables y prueba el acceso desde la misma conexión. | La definición de la tabla del usuario se mantuvo fuera del laboratorio. |
| Cuadrícula · revisión y sesión | `PASSED` en H2, `UI_VERIFIED` en Windows | `QueryEditIntegrationTest` verifica alcance, uso único, auditoría sin valores de fila, fallo de reversión y fallo al restablecer Auto-commit después de confirmar. `QueryGridIntegrationTest` cambia la transacción mientras está abierto el diálogo y comprueba que el borrador permanece y la fila no cambia. | Prueba gráfica en Linux y macOS y pruebas de transacción en más dialectos. |
| Cuadrícula · rol restringido y estado incierto | `REAL_ENGINE_VERIFIED` en PostgreSQL 16.9 y `PASSED` en prueba JDBC | JDBC 42.7.14 devuelve SQLSTATE 42501 al rol sin permiso de escritura y la fila conserva el valor original. `ManagedConnectionTest` comprueba que una sesión con un resultado incierto bloquea confirmaciones y nuevas ejecuciones, incluidas las sentencias que ya estaban abiertas. | Laboratorio con permisos diferenciados en los demás motores. |
| CLI · exclusión y pérdida de sesión en promoción | `REAL_ENGINE_VERIFIED` en PostgreSQL 16.9 | `NativePostgresRestoreTest` comprueba exclusión entre conexiones y termina el backend titular. La operación no puede seguir en otra sesión sin el bloqueo. Se usa staging aislado con TLS y JDBC 42.7.14. | Ensayar pérdida de sesión con MySQL, SQL Server y Oracle. |
| Aprobación del editor | `PASSED` en H2 y PostgreSQL 16.9 | `QuerySafetyTest` rechazó cambios de esquema, transacción y texto, y el reúso de la aprobación. `NativePostgresRestoreTest` cerró un backend aislado y confirmó el bloqueo de la aprobación anterior tras reconectar con JDBC 42.7.14. | Roles y dialectos adicionales. |
| Bytes revisados de una restauración | `PASSED` en H2, SQLite y MariaDB 12.3.3 | `PortableBackupServiceTest` editó el original durante la importación y el respaldo portátil en H2. `SqlTransferIntegrationTest` verificó la misma carrera en MariaDB nativa con JDBC 4.0.0. Ambos restauraron los valores revisados. Pasó además la restauración SQLite. | Caída y recuperación en Oracle Free. |
| Estado de la conexión durante un lote | `PASSED` | `ManagedConnectionTest` mantuvo bloqueada la sesión en un hilo y leyó desde otro el estado de conexión, Auto-commit, solo lectura, catálogo y esquema. | Medir latencia con carga real. |
| 0.19.137 · Destino de scripts y reportes programados | `PASSED` en H2 y SQLite, `REAL_ENGINE_VERIFIED` en PostgreSQL 16.9 y MariaDB 12.3.3 | H2 ejecutó una escritura y un reporte en el esquema elegido ante una tabla homónima. Un esquema inexistente se bloqueó antes de escribir. SQLite validó el archivo abierto. PostgreSQL con TLS conservó el identificador de esquema y ejecutó un bloque con comillas de dólar. MariaDB cambió al catálogo elegido y conservó intacta la tabla homónima de origen. | Verificar SQL Server y Oracle con catálogos y esquemas homónimos, así como el comportamiento con más roles. |
| 0.19.136 · Ejecutor de tareas e interrupción después de escritura | `PASSED` en H2 y `REAL_ENGINE_VERIFIED` en PostgreSQL 16.9 | `ScheduledTaskProcessLockTest` termina el proceso después de que H2 confirma el commit. El nuevo proceso conserva una sola fila, bloquea ambos tipos de ejecución y mantiene la revisión al guardar otra tarea desde una instancia desactualizada. PostgreSQL en Windows con JDBC 42.7.14 y TLS verificado confirmó un DML real antes de detener el ejecutor y bloqueó la repetición tras reiniciar. | Repetir las interrupciones en migraciones que escriben y en otros motores. |
| SQL programado y reportes | `PASSED` en H2 | `CsvJobsIntegrationTest` verificó aprobación, resultado y bloqueo al cambiar el perfil. El reporte rechazó `NEXT VALUE FOR` y la secuencia conservó su siguiente valor. | Otros dialectos y rutas de tareas. |
| Batería completa de cuadrícula y promoción CLI | `PASSED` | `test.ps1` y `tools/verify-desktop.py` terminaron con código 0 en Windows y Java 17. El laboratorio de PostgreSQL usó el mismo JAR que los cinco paquetes. Registro en `build/excellence-grid-promotion-tests.log`. | Oracle Free y verificaciones con permisos nativos en motores adicionales. |
| Batería completa del candidato de aprobación SQL | `PASSED` | `test.ps1` y las regresiones de `tools/verify-desktop.py` terminaron con código 0 en Windows y Java 17. Registro local en `build/excellence-write-guard-tests.log`. | Validaciones nativas y gráficas para otros entornos. |
| Batería completa del candidato anterior | `PASSED` | `test.ps1` terminó con código 0 en Windows y Java 17. Registro local en `build/excellence-0133-final-tests.log`. | Validaciones nativas y gráficas que requieren los entornos indicados en esta matriz. |
| Paquetes de cuadrícula y promoción CLI | `BUILD_VERIFIED` en cinco combinaciones | Windows x64, Linux x64 y ARM64, macOS Intel y Apple Silicon comparten el JAR comprobado. Verificados SHA-256, tamaños, scripts y arquitecturas. El ZIP Windows arrancó con su Java integrado. Registro en `build/excellence-grid-promotion-packages.log`. | Arranque nativo de este candidato en Linux y macOS. El manifiesto local BETA usa un dominio de pruebas. |
| Paquetes del candidato de aprobación SQL | `BUILD_VERIFIED` en cinco combinaciones | `tools/verify-platforms.py` comprobó hashes, tamaños, binarios y el mismo JAR. `tools/verify-desktop.py` arrancó el candidato Windows. Paquetes en `build/excellence-0133-write-guard/packages`. | Arranque del candidato en Linux y macOS. |
| Paquetes del candidato anterior | `BUILD_VERIFIED` en cinco combinaciones | `tools/verify-platforms.py` comprobó tamaños y hashes del manifiesto, arquitecturas, dependencias y coincidencia exacta del JAR. `tools/verify-desktop.py` arrancó el ZIP BETA de Windows con su runtime. | Arranque del candidato en Linux y macOS. |
| Actualizador Windows | `PASSED` local | El fallo provocado al relanzar restauró el ejecutable anterior y limpió la preparación en una ruta Unicode. `UpdateServiceTest`. | Ensayar instalación firmada y elevación restringida. |
| MySQL, MariaDB y SQL Server | `REAL_ENGINE_VERIFIED` | Migración, verificación y compensación en Docker sobre 0.19.138. SQL Server también restauró un respaldo lógico. [Matriz remota](https://github.com/alexo8ec/IDE_Bases/actions/runs/47692548566) | Roles, versiones y ediciones adicionales. |
| PostgreSQL 16.4 y descarga JDBC | `REAL_ENGINE_VERIFIED` | Docker ejecutó el ciclo de migración, verificación y compensación con JDBC 42.7.14. Pasaron la función traducida, el índice funcional filtrado y CHECK. `SecureDownloadTest` cubre el reintento tras HTTP 429 y 503 que bloqueó la ejecución anterior. [Registro PostgreSQL](https://github.com/alexo8ec/IDE_Bases/actions/runs/47692548566/job/146220289663) | Roles de staging e interrupciones en transferencias entre motores. |
| Oracle Free 23.5 | `REAL_ENGINE_VERIFIED` | Docker recuperó la huella al compensar y rechazó `verify.sql` vacío. La restauración en un segundo contenedor conservó Unicode, RAW(16), el valor predeterminado y la clave primaria. [Registro Oracle](https://github.com/alexo8ec/IDE_Bases/actions/runs/47692548566/job/146220289635) | Ampliar cobertura a otros roles y tipos propietarios. |
| Production Guardian de operaciones masivas | `PASSED` en H2 y SQLite | `DatabaseTableMaintenanceTest` confirma dependencias, preservación de vistas, alcance, destino exacto, rechazo de revisión reutilizada, cambio de plan, sesión distinta y transacción abierta. El archivo de auditoría se comprueba en una carpeta temporal. H2 también verifica el diagnóstico tras un cambio parcial, una reversión fallida y un fallo al restaurar el estado de una sesión tras confirmar la transacción. | Extender a otras escrituras y reproducir esos fallos y permisos en motores nativos adicionales. |
| Mantenimiento PostgreSQL y promoción TLS | `REAL_ENGINE_VERIFIED` | `NativePostgresRestoreTest` en PostgreSQL 16.9, controlador fijado 42.7.14 y perfil temporal. Se rechazó la revisión anterior a la reconexión, se preservaron vistas y se revirtió un DROP con dependencias. También se restauró el respaldo y se promovió una migración a staging desechable mediante TLS. | Roles de staging externo y controlador fijado en el trabajo Docker. |
| Diálogo de confirmación | `UI_VERIFIED` en Windows | `DialogPositionTest` comprobó el centrado, Cancelar como opción predeterminada y el botón habilitado solo con el nombre exacto del destino. | Prueba gráfica de la interacción en Linux y macOS. |
| Promoción de publicación | `PASSED` en CI | La publicación 0.19.138 verificó nuevamente el candidato aprobado, actualizó `main/dist` y sincronizó GitHub Releases. [Registro de publicación](https://github.com/alexo8ec/IDE_Bases/actions/runs/47692548566/job/146221996195) | Firma y cadena de confianza de los metadatos en la última etapa. |

El resto de la matriz conserva casos de los cortes anteriores. **Corte histórico reproducido** · 0.19.118 · 3 de diciembre de 2026 · commit `85aa027`.

## Estados

- **IMPLEMENTATION:** `IMPLEMENTED`, `PARTIAL`, `MISSING`, `UNSUPPORTED`.
- **VERIFICATION:** `UNIT_TESTED`, `CONTRACT_TESTED`, `INTEGRATION_TESTED`, `REAL_ENGINE_VERIFIED`, `UI_VERIFIED`, `NOT_VERIFIED`, `BLOCKED`.
- **SESSION_RESULT:** `PASSED`, `FAILED`, `BLOCKED`, `NOT_RUN`.

`UI_VERIFIED` solo se usa cuando existe una ejecución gráfica reproducible del escenario; una prueba Swing headless no alcanza ese nivel. `BUILD_VERIFIED` describe una compilación o verificador de artefactos, no una prueba de motor.

## Evidencia reproducida en esta sesión

| Escenario | Implementación | Evidencia | Resultado de sesión | Motor / versión / driver / rol | Commit · comando · fecha | Evidencia redactada | Limitación |
|---|---|---|---|---|---|---|---|
| Compilación y paquete | IMPLEMENTED | BUILD_VERIFIED | PASSED | Java 17.0.20; sin motor | `85aa027` · `build.ps1` · 2026-12-03 | `Compilacion lista`; `verify-release-artifacts.ps1` verificó 0.19.118 | No incluye firma pública ni laboratorio Docker |
| Sandbox H2 en memoria | IMPLEMENTED | INTEGRATION_TESTED | PASSED | H2 local 2.x (`build/h2-test.jar`); rol de prueba | `85aa027` · `MigrationSandboxServiceTest` · 2026-12-03 | aislamiento, `verify.sql`, limpieza compensatoria y cancelación OK | H2 no acredita compatibilidad de otro motor |
| Sandbox SQLite temporal | IMPLEMENTED | INTEGRATION_TESTED | PASSED | SQLite JDBC local; archivo temporal; rol de prueba | `85aa027` + cambios locales · `SandboxProvidersTest`, `SQLiteConnectionTest`, `SQLiteMetadataReaderTest` · 2026-12-03 | archivo creado antes de abrirlo, SELECT, solo lectura, rollback y `table_xinfo` OK | WAL, FTS y bases adjuntas no cubiertos |
| Proveedores Docker Compose | IMPLEMENTED | CONTRACT_TESTED | BLOCKED | MySQL/MariaDB/PostgreSQL/SQL Server/Oracle; Docker CLI/daemon ausente | `85aa027` · `SandboxProvidersTest`; `Get-Command docker` · 2026-12-03 | selección de proveedores y aprovisionamiento de Compose/env OK; Docker no disponible | Falta servidor aislado, versión, edición, driver y permisos efectivos |
| Aprobación ligada al artefacto | IMPLEMENTED | INTEGRATION_TESTED | PASSED | H2 local; rol de prueba | `85aa027` · `MigrationApprovalServiceTest` · 2026-12-03 | hash, lectura, validación e invalidación tras cambiar artefacto OK | Falta revalidación contra cada motor real |
| Políticas por ambiente y destino | IMPLEMENTED | INTEGRATION_TESTED | PASSED | Fixture JDBC; rol de prueba | `85aa027` · `MigrationEnvironmentPolicyTest` · 2026-12-03 | solo lectura, producción, destino cerrado y aprobación incompleta bloqueados | Privilegios reales del servidor pendientes |
| Copia con staging | IMPLEMENTED | INTEGRATION_TESTED | PASSED | H2 local; rol de prueba | `85aa027` · `TableCopyStagingTest`, `TransferCompatibilityPolicyTest` · 2026-12-03 | reemplazo protegido, preservación y políticas STRICT/COMPATIBLE/BEST_EFFORT OK | Faltan pruebas reales multimotor |
| Comparación DevOps y tres vías | IMPLEMENTED | INTEGRATION_TESTED | PASSED | Fixture JDBC; sin servidor real | `85aa027` · `DatabaseDevOpsPanelTest`, `ThreeWaySchemaDiffTest`, `ThreeWayReviewPanelTest` · 2026-12-03 | selector visible tras comparación asíncrona; panel tres vías redimensionable y fuentes accesibles | UI completa y HiDPI requieren sesión gráfica |
| Cliente IA | PARTIAL | CONTRACT_TESTED | BLOCKED | HTTP local de prueba; rol de prueba | `85aa027` · `AiClientTest` · 2026-12-03 | PASSED con permiso de loopback; ejecución estándar quedó bloqueada por `Permission denied: connect` del entorno | No se contactó Vicky ni servicios externos; token y Tailscale no se verificaron |
| Laboratorios reales | PARTIAL | REAL_ENGINE_VERIFIED | BLOCKED | Todos los motores Docker | `85aa027` · sin Docker disponible · 2026-12-03 | No se ejecutó ningún servidor real ni se usaron credenciales | Requiere Docker/Podman, imágenes fijadas, drivers y credenciales temporales |

## Quality gate P0.1

| Área | Implementación | Verificación | Evidencia | Limitación actual |
|---|---|---|---|---|
| Compilación Java 17 | IMPLEMENTED | UNIT_TESTED | `build.ps1` completó la compilación del JAR 0.19.106 | No sustituye pruebas de ejecución |
| Políticas de transferencia y defaults por columna | IMPLEMENTED | UNIT_TESTED | `TransferCompatibilityPolicyTest`, `TableCopyDialectTest`, batería integral `test.ps1` | Falta prueba real de cada versión de motor |
| Reemplazo protegido mediante staging | IMPLEMENTED | INTEGRATION_TESTED | `TableCopyStagingTest` con H2 y batería integral `test.ps1` | Falta laboratorio real por motor; SQL Server y motores no soportados rechazan el reemplazo de forma segura |
| Catálogo normalizado e inmutabilidad | IMPLEMENTED | UNIT_TESTED | `MetadataCatalogTest` | Fixture JDBC, no servidor real |
| Caché e invalidación | IMPLEMENTED | UNIT_TESTED | `MetadataCatalogCacheTest` | Caché en memoria por sesión |
| Cancelación de catálogo | IMPLEMENTED | UNIT_TESTED | `MetadataCatalogCancellationTest` | No mide cancelación de red por motor |
| Dependencias set-based | IMPLEMENTED | CONTRACT_TESTED | `MetadataDependencyReaderTest` | Permisos y versiones reales pendientes |
| Frontera de adaptadores y listados nativos | PARTIAL | CONTRACT_TESTED | `DatabaseAdapterTest`, `SchemaCatalogAdapterTest`, `MysqlNativeCatalogTest`, `PartitionCatalogAdapterTest`, `PostgresRoutineAdapterTest`, `OracleRoutineAdapterTest`, `MongoNativeClientTest` y `MongoCatalogSupportTest` | Faltan laboratorios reales por versión, edición y permisos |
| Particiones nativas | PARTIAL | CONTRACT_TESTED | `PartitionCatalogAdapterTest`; SQL por `INFORMATION_SCHEMA.PARTITIONS`, `pg_inherits` y `ALL_TAB_PARTITIONS` | No se afirma soporte para subparticiones ni se sustituye la prueba contra servidores reales |
| Catálogo FULL sobre más de 200 tablas | IMPLEMENTED | UNIT_TESTED | `MetadataCatalogFullModeTest` | El recorrido JDBC completo aún debe medirse por motor |
| Objetos nativos en snapshots | PARTIAL | CONTRACT_TESTED | `MetadataCatalogNativeObjectsTest` verifica más de un esquema visible en PostgreSQL; MySQL/MariaDB ya recorren rutinas, triggers y eventos por `information_schema` | Todos los motores requieren laboratorios reales y permisos diferenciados |
| Cobertura y estado de objetos | IMPLEMENTED | UNIT_TESTED | `MetadataCatalogCoverageTest` | Integrar estados en UI/CLI/MCP y validar permisos reales |
| Capacidades observadas frente a teóricas | IMPLEMENTED | UNIT_TESTED | `MetadataCatalogTest` | Falta poblar rutinas y triggers en catálogos nativos completos |
| Comparación Database DevOps | PARTIAL | REAL_ENGINE_VERIFIED | `DevOpsCompactWindowTest`, `DevOpsCancellationTest`, `NativePostgresDevOpsConcurrencyTest` y `MigrationSandboxServiceTest` | Windows verificó la revisión gráfica y PostgreSQL 16.9 verificó el esquema activo y la cancelación con sesiones concurrentes. Quedan más roles y ambientes, y los recorridos gráficos en Linux y macOS. |
| Sandbox de migraciones | PARTIAL | INTEGRATION_TESTED | `MigrationSandboxServiceTest` ejecuta H2 en memoria, `up/verify/down`, huella estructural, cancelación y rechazo de destinos no aislados | Faltan laboratorios reales de MySQL/MariaDB, PostgreSQL, SQL Server y Oracle |
| Resultados SQL y edición | IMPLEMENTED | INTEGRATION_TESTED | `QueryGridIntegrationTest`, `QuerySafetyTest` | Pruebas reales por permisos pendientes |
| Pestañas y contexto de catálogo | IMPLEMENTED | INTEGRATION_TESTED | `QueryTabsTest`, `QuerySafetyTest` | UI completa requiere sesión gráfica |
| Iconos, temas y contraste | IMPLEMENTED | UI_VERIFIED | `AppearanceTest`, `ButtonContrastTest` | Debe repetirse con matriz HiDPI |
| Diagrama ER | PARTIAL | UI_VERIFIED en Windows | `DiagramLayoutTest`, `DiagramCardSizingTest`, `DiagramToolbarTest`, `LargeDiagramRestoreTest` | Medir memoria, latencia de interacción y desempeño en otros sistemas con los mismos tamaños |
| SQLite | PARTIAL | CONTRACT_TESTED | `SQLiteConnectionTest`, `SQLiteMetadataReaderTest` crea un trigger en el archivo temporal y lo recupera desde `sqlite_master`, `SqliteNativeCatalogTest` y pruebas de objetos | WAL, FTS, bases adjuntas y restauración real pendientes |
| MySQL/MariaDB | PARTIAL | CONTRACT_TESTED | `MysqlTableDesignTest`, contratos de metadatos | Laboratorio real por versión pendiente |
| PostgreSQL | PARTIAL | CONTRACT_TESTED | `PostgresSupportTest`, `PostgresRoutineAdapterTest` | RLS, publicaciones y permisos reales pendientes |
| Oracle | PARTIAL | CONTRACT_TESTED | `OracleRoutineAdapterTest` | CDB/PDB, DBMS_XPLAN y permisos reales pendientes |
| SQL Server | PARTIAL | CONTRACT_TESTED | `EngineAdministrationTest`, pruebas de catálogo | Query Store, Agent y ediciones reales pendientes |
| MongoDB | PARTIAL | UNIT_TESTED | `MongoCatalogSupportTest`, `MongoNativeClientTest` | CRUD, Explain, edición documental y servidor real pendientes |
| Cliente IA | PARTIAL | CONTRACT_TESTED | `AiClientTest` pasó con un servidor HTTP local; la conectividad externa de Vicky respondió `401 No autorizado` sin credenciales | La prueba local no valida el modelo real de Vicky; para usarlo se necesita el token privado y Tailscale activo |

## Canales de entrega

| Canal | Criterio | Estado |
|---|---|---|
| NIGHTLY | Suite amplia, benchmarks y pruebas de laboratorio disponibles; manifiesto aislado por canal | CONTRATO EN WORKFLOW |
| BETA | Quality gate P0, pruebas de integración, paquete reproducible y manifiesto aislado por canal | CONTRATO EN WORKFLOW |
| STABLE | Ninguna prueba crítica fallida o saltada, artefactos y hashes verificados en `dist` | PARCIAL |

La selección de canal está implementada en `.github/workflows/publish.yml` mediante `workflow_dispatch.channel` y se valida en el manifiesto (`channel`). `STABLE` conserva las rutas históricas; `BETA` y `NIGHTLY` se publican bajo `dist/channels/beta` y `dist/channels/nightly`. Esto no equivale todavía a una matriz de pruebas reales por canal ni a una publicación remota: el workflow debe ejecutarse y sus artefactos deben revisarse antes de promocionar una entrega.

Una ejecución bloqueada se conserva como `BLOCKED`; no se convierte en aprobada por omisión.
