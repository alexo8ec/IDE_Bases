# Benchmarks reproducibles

No se inventan cifras. Cada benchmark debe registrar hardware, motor, versión, driver, latencia, cantidad de objetos/filas, duración, memoria máxima, errores y resultado de verificación.

El repositorio dispone de mediciones de consultas, operaciones en segundo plano, catálogo y transferencias. Los registros de cada ensayo permiten comparar versiones con las mismas condiciones por motor.

## Línea base de catálogo y transferencia

El escenario `performance-baseline` usa una instancia nueva de PostgreSQL, MySQL o MariaDB y un origen SQLite temporal. Se ejecuta una versión del JAR a la vez y se conserva el mismo equipo, controlador, motor y protocolo de red al comparar dos JAR. El programa verifica el directorio de datos de la instancia antes de sembrar el catálogo. El usuario de medición tiene `SELECT` e `INSERT` en el espacio del ensayo. Una sesión separada prepara el catálogo y vacía el destino entre muestras. Una tarea se mide a la vez en loopback sin latencia artificial. PostgreSQL y MySQL usan TLS. MariaDB usa el perfil local sin TLS.

| Operación | Datos | Calentamientos y muestras |
|---|---|---:|
| Selector y detalle | Listar 100, 500, 1.000 o 5.000 tablas y leer las 12 columnas de una tabla elegida | 3 y 20 por tamaño |
| Instantánea del catálogo | Leer tablas y columnas para cada tamaño | 3 y 20 por tamaño |
| Copia reanudable | Copiar 5.001 padres y 5.001 hijos desde SQLite con verificación de contenido y de las 5.001 relaciones | 2 y 5 |
| Consulta | Leer 251 filas a partir de la posición 4.000 y verificar límites y contenido | 3 y 20 |
| Cancelación | Interrumpir el consumidor de la exportación al llegar la primera fila y comprobar que se puede reutilizar la sesión | 0 y 5 |

El p95 es el percentil empírico por rango. Con cinco muestras equivale al máximo observado. El pico de heap es el mayor uso observado por el muestreador cada 5 ms. El tiempo de copia incluye las conexiones de la tarea, la planificación, el registro de avance y la verificación. El borrado del destino queda fuera de esa medición.

Para repetir, ejecutar el lanzador de PostgreSQL o el de MySQL/MariaDB con `--scenario performance-baseline --sqlite-driver <ruta>` y los argumentos del motor, del controlador y de `--jar`. Conservar los registros y los SHA-256 de ambos JAR. [Escenario común](../tests/com/nexodb/db/NativePerformanceBaseline.java) · [Lanzador PostgreSQL](../tools/verify-postgres-diagram.py) · [Lanzador MySQL y MariaDB](../tools/verify-mariadb-desktop.py)

La comparación se ejecutó en Windows 11 x64, AMD Ryzen 7 5700U, Java 17.0.20.1 y 256 MiB de heap. El origen usó SQLite JDBC 3.51.0.0. El JAR de referencia tiene SHA-256 `D135629839A09C54097AF1912C346AF7820DC4B0DEAFBAB1ABD6743EDAF06D9D`. El candidato tiene SHA-256 `16E9C976A90C7C1FDBE11C72D94E2F482558454EA7742362FBDBD2F782C6ABA4`. El cambio entre ambos se limita a la capa de conexión. [Comparación de clases](../build/qa-019210-performance-baseline/class-comparison.log)

| Motor y controlador | Listado y detalle p95 · ms | Instantánea p95 · s | Copia verificada p95 · s | Paginación p95 · ms | Cancelación p95 · ms |
|---|---:|---:|---:|---:|---:|
| PostgreSQL 16.9 · PgJDBC 42.7.14 | 214,51 → 95,09 | 7,47 → 1,97 | 5,35 → 3,27 | 21,01 → 7,37 | 4,19 → 1,88 |
| MySQL 8.4.13 · Connector/J 26.10.0 | 183,02 → 169,67 | 7,34 → 5,92 | 3,46 → 3,36 | 16,18 → 13,96 | 13,03 → 30,02 |
| MariaDB 12.3.3 · Connector/J 4.0.0 | 3.484,38 → 7.411,46 | 11,57 → 12,27 | 3,04 → 2,99 | 8,57 → 6,81 | 1,38 → 5,45 |

Las flechas indican referencia → candidato. Las columnas de catálogo corresponden a 5.000 tablas. Los registros incluyen los tamaños menores, p50 y pico de heap. [PostgreSQL de referencia](../build/qa-019210-performance-baseline/postgresql-reference.log) · [PostgreSQL candidato](../build/qa-019210-performance-baseline/postgresql-candidate.log)

La primera serie de MySQL mostró mayor latencia de cancelación para el candidato. La repetición con `performance-cancel` ejecutó tres calentamientos y 30 cancelaciones por JAR. El p95 pasó de **9,75 a 7,85 ms**, y cada cancelación permitió reutilizar la sesión. [MySQL de referencia](../build/qa-019210-performance-baseline/mysql-reference.log) · [MySQL candidato](../build/qa-019210-performance-baseline/mysql-candidate.log) · [Repetición de referencia](../build/qa-019210-performance-baseline/mysql-reference-cancel.log) · [Repetición del candidato](../build/qa-019210-performance-baseline/mysql-candidate-cancel.log)

La primera comparación de MariaDB mostró variación en el catálogo de 5.000 tablas. El escenario `performance-catalog` con `--reference-jar <ruta>` volvió a medirlo en una sola instancia desechable con el orden candidato, referencia, referencia y candidato. Cada ejecución usó una JVM nueva, un calentamiento y dos muestras por operación. El máximo de las cuatro muestras del listado y detalle fue **3,43 s → 3,36 s**. El máximo de la instantánea fue **10,58 s → 7,13 s**. El mayor tiempo del candidato en la primera serie no se repitió con la instancia compartida. [MariaDB de referencia](../build/qa-019210-performance-baseline/mariadb-reference.log) · [MariaDB candidato](../build/qa-019210-performance-baseline/mariadb-candidate.log) · [Repetición alternada](../build/qa-019210-performance-baseline/mariadb-catalog-repeat.log)

En MariaDB, las 30 muestras adicionales de cancelación dieron **3,17 → 3,13 ms** en p95. La sesión siguió disponible después de cada intento. [Repetición de referencia](../build/qa-019210-performance-baseline/mariadb-reference-cancel.log) · [Repetición del candidato](../build/qa-019210-performance-baseline/mariadb-candidate-cancel.log)

## Transferencias por lotes con latencia

Los ensayos en Windows 11 x64 usaron el AMD Ryzen 7 5700U del laboratorio, Java 17, origen SQLite sintético y cuentas de destino limitadas. Cada destino recibió 25.001 filas padre y 25.001 hijas. Un intermediario TCP en loopback añadió demoras de 1 a 3 ms por bloque y descartó el acuse del quinto `COMMIT`. Dos reintentos quedaron bloqueados y se cancelaron mientras otra sesión leía catálogo y datos. Durante la recuperación y la repetición siguieron las consultas y las lecturas periódicas de catálogo.

| Motor y controlador | Recuperación y repetición | Consultas durante la recuperación | p95 de esas consultas | Suma de picos de heap | Cancelaciones con bloqueo |
|---|---:|---:|---:|---:|---:|
| PostgreSQL 16.9 · PgJDBC 42.7.14 | 118,82 s | 221 | 82,33 ms | 93 MiB | 154,16 / 125,05 ms |
| MySQL 8.4.13 · Connector/J 26.10.0 | 120,39 s | 214 | 148,33 ms | 106 MiB | 1.230,79 / 516,12 ms |
| MariaDB 12.3.3 · Connector/J 4.0.0 | 132,03 s | 245 | 63,71 ms | 155 MiB | 97,04 / 65,08 ms |

En cada motor, el destino conservó 1.250 filas al perder el acuse, recuperó 48.752 y verificó 25.001 relaciones. El reintento conservó la escritura independiente y la repetición insertó cero filas. MySQL y MariaDB usaron 195 inserciones de varias filas durante la recuperación. Las cifras de heap suman los picos de sus áreas y los tiempos corresponden a ejecuciones locales bajo carga. [PostgreSQL](../build/qa-019210-transfer-stress-postgresql-final.log) · [MySQL](../build/qa-019210-transfer-stress-mysql-final.log) · [MariaDB](../build/qa-019210-transfer-stress-mariadb-final.log)

Los verificadores nativos reproducen el escenario con `--concurrent-stress --cut-network --checkpoint-rows 25001 --checkpoint-batch 5`. En MySQL y MariaDB se añade `--require-compact` para comprobar el uso de inserciones múltiples. [Lanzador PostgreSQL](../tools/verify-postgres-diagram.py) · [Lanzador MySQL y MariaDB](../tools/verify-mariadb-desktop.py)

## Cancelación de transferencias bloqueadas

PostgreSQL 16.9 y PgJDBC 42.7.14 usaron TLS de loopback en Windows 11 x64, Java 17 y un límite de 128 MiB de heap. Cada ensayo movió 1.251 filas padre y 1.251 hijas entre dos esquemas con cuentas distintas. Una sesión propietaria mantuvo un bloqueo de escritura sobre las hijas. Desde otras sesiones se leyó el catálogo de origen y se hicieron 20 consultas de conteo mientras la escritura esperaba. El heap se muestreó cada 10 ms.

| Escala | p95 de consulta independiente | Espera desde pulsar Cancelar hasta liberar la operación | Pico de heap observado |
|---|---:|---:|---:|
| 100 % | 2,81 ms | 331,70 ms | 24,38 MiB |
| 200 % | 2,52 ms | 286,07 ms | 22,17 MiB |

Cada ensayo mantuvo el bloqueo hasta que el diálogo terminó de cancelar. El reintento verificó las 1.251 relaciones y la repetición insertó cero filas. Son dos ejecuciones locales con bases desechables. [100 %](../build/qa-019210-transfer-cancel-desktop-1x.log) · [200 %](../build/qa-019210-transfer-cancel-desktop-2x.log) · [Escenario](../tests/com/nexodb/ui/NativePostgresTransferCancellationTest.java)

El ensayo separado de recuperación cortó el acuse TCP del quinto `COMMIT` e introdujo latencia variable. PostgreSQL recuperó y repitió una transferencia de 50.002 filas en 67,82 s con un p95 de 11,06 ms por búsqueda de clave. MySQL recuperó y repitió 10.002 filas en 92,96 s con un p95 de 11,87 ms. Su ensayo de 50.002 filas quedó inconcluso al alcanzar 480 s. Los tamaños y las rutas de ejecución difieren entre motores. [PostgreSQL](../build/qa-019210-transfer-cancel-postgres-network.log) · [MySQL con 10.002 filas](../build/qa-019210-transfer-cancel-mysql-bounded.log)

## Paginación y exportación de resultados grandes

El candidato sobre 0.19.210 leyó **100.003 filas** con un contenido de 2.048 bytes por fila y un límite de **96 MiB de heap**. Se midieron páginas de 251 filas, el desplazamiento 95.000 y el cursor por clave desde la misma posición. Cada ruta hizo tres calentamientos y 20 muestras. El heap se muestreó cada 5 ms y antes y después de cada consulta paginada. Las cifras reflejan el heap total observado durante la operación.

Los ensayos usaron conexiones locales en Windows 11 x64 con un AMD Ryzen 7 5700U, 16 procesadores lógicos y Java 17.0.20.1. Oracle Free corrió en una VM Debian 12 x64 de cuatro vCPU con Java 17.0.21. Algunas pruebas compartieron el equipo durante la medición. El p95 describe estas ejecuciones y puede variar con la carga y la red.

| Motor y controlador | p95 inicial / desplazamiento / clave (ms) | Pico por ruta (MiB) | Pico total (MiB) | Cancelación (ms) |
|---|---:|---:|---:|---:|
| PostgreSQL 16.9 · JDBC 42.7.14 | 12,56 / 37,50 / 29,30 | 60,80 / 60,77 / 60,80 | 61,49 | 7,09 |
| MySQL 8.4.13 · JDBC 26.10.0 | 15,66 / 54,47 / 14,02 | 59,90 / 61,45 / 61,45 | 62,50 | 18,22 |
| MariaDB 12.3.3 · JDBC 4.0.0 | 30,72 / 86,09 / 20,86 | 58,84 / 59,28 / 58,82 | 59,37 | 10,54 |
| SQL Server LocalDB 17.0.4025.3 · JDBC 13.2.1 | 12,28 / 39,08 / 41,09 | 60,63 / 60,88 / 59,70 | 61,24 | 17,26 |
| Oracle Free 23.26.4 · JDBC 23.5.0.24.07 | 21,57 / 110,54 / 21,57 | 34,66 / 34,63 / 34,66 | 49,84 | 5,38 |
| H2 2.4.240 · JDBC 2.4.240 | 20,11 / 19,20 / 24,15 | 78,13 / 74,69 / 76,13 | 94,67 | 7,94 |
| SQLite 3.51.0 · JDBC 3.51.0.0 | 29,04 / 26,19 / 14,99 | 76,00 / 75,87 / 76,00 | 76,51 | 5,59 |

Una inserción en otra sesión precedió a la siguiente página por clave. Cada prueba verificó el orden, el contenido, el total, la última página y la conservación de un archivo existente al cancelar. H2 usó un servidor loopback, un archivo desechable y `MAX_MEMORY_ROWS=500`. SQLite usó un archivo temporal abierto en solo lectura. La prueba de PostgreSQL con el JAR anterior terminó por agotamiento de heap a igualdad de datos y límite. [Escenario reproducible](../tests/com/nexodb/db/NativeQueryStreamingTest.java) · [PostgreSQL](../build/qa-019210-streaming-postgresql-candidate.log) · [MySQL](../build/qa-019210-streaming-mysql-custom-final.log) · [MariaDB](../build/qa-019210-streaming-mariadb-final.log) · [SQL Server](../build/qa-019210-streaming-sqlserver-final.log) · [Oracle](../build/qa-019210-streaming/oracle-final/debian-console.log) · [H2 y SQLite](../build/qa-019210-streaming-embedded-final.log)

El escenario se selecciona con `--scenario paging` en los verificadores de PostgreSQL y MySQL/MariaDB y con `-Scenario Paging` en el de LocalDB. La variante `embedded` recibe las rutas de los controladores H2 y SQLite. El ensayo de Oracle monta el JAR y el ejecutor en una VM con disco temporal y comprueba sus sumas SHA-256 antes de sembrar los datos de prueba. [PostgreSQL](../tools/verify-postgres-diagram.py) · [MySQL/MariaDB](../tools/verify-mariadb-desktop.py) · [LocalDB](../tools/verify-localdb-diagram.ps1) · [Ejecutor de Oracle](../build/qa-019210-streaming/oracle-share-final/verify.sh)

## Concurrencia en Database DevOps · 0.19.166

La prueba local usó Windows, Java 17 con un máximo de 128 MiB de heap, PostgreSQL 16.9 y PgJDBC 42.7.7 por TLS de loopback. El catálogo contenía 220 tablas en el esquema de trabajo. Una sesión bloqueó el catálogo mientras DevOps volvía a leerlo. Otra sesión ejecutó una consulta independiente en 2 ms en esa ejecución. Tras cancelar, DevOps conservó las filas anteriores y el siguiente intento mostró las tablas nuevas. [Registro](../build/qa-devops-postgres-019166/postgres-devops.log) · [Prueba reproducible](../tests/com/nexodb/ui/NativePostgresDevOpsConcurrencyTest.java)

## Selector de relaciones PostgreSQL · 0.19.161

Medición local con Windows, AMD Ryzen 7 5700U, 16 procesadores lógicos, Java 17 con heap limitado a 512 MiB, PostgreSQL 16.9 y PgJDBC 42.7.7 por TLS de loopback. El esquema de prueba contenía 400 tablas con 24 columnas cada una. Se alternó el orden de las dos rutas durante cuatro calentamientos y 20 muestras por ruta.

| Lectura de metadatos | p50 | p95 |
|---|---:|---:|
| Lectura conjunta de las columnas del esquema | 706,3 ms | 737,5 ms |
| Lista de tablas y columnas de la tabla elegida | 21,6 ms | 23,1 ms |

Cada ejecución verificó el total de tablas y las columnas del destino. Se midió el tiempo de lectura JDBC y preparación de metadatos. Quedan por medir el heap por escenario y el efecto de latencia remota. El [verificador](../tools/verify-postgres-diagram.py) repite la medición con `--scenario benchmark`. [Registro](../build/qa-postgres-fk-019161/postgres-benchmark-final.log)

## Repetición nativa · 0.19.146 y 0.19.147

El 6 de diciembre de 2026 se ejecutó `NativePostgresPerformanceProbe` en
Windows 11, 16 procesadores lógicos, PostgreSQL 16.9 y PgJDBC 42.7.14.
Cada JVM Java 17.0.20.1 tuvo un límite de 512 MiB. Se usaron clústeres
temporales con TLS de loopback, una operación a la vez, tres calentamientos
y 20 muestras por escenario. La copia utilizó dos sesiones y comparó las
10 000 filas por contenido después de cada medición.

Cada celda recoge p50 y p95 en ms y pico de heap muestreado en MiB. La primera
tanda ejecutó 0.19.146 y después 0.19.147. La segunda invirtió el orden.

| Escenario | 0.19.146 · primera | 0.19.147 · primera | 0.19.147 · segunda | 0.19.146 · segunda |
|---|---:|---:|---:|---:|
| Catálogo FAST · 100 tablas | 40,52 / 81,38 / 150,3 | 40,38 / 76,36 / 145,2 | 37,87 / 61,90 / 145,4 | 38,92 / 68,36 / 148,3 |
| Catálogo FAST · 500 tablas | 143,80 / 158,44 / 148,9 | 164,49 / 187,46 / 150,3 | 75,20 / 80,29 / 146,3 | 142,87 / 147,00 / 150,3 |
| Copia de 10 000 filas | 689,30 / 787,82 / 150,8 | 725,10 / 878,93 / 150,7 | 675,22 / 686,66 / 150,9 | 693,82 / 710,38 / 150,9 |

El aumento de p95 en catálogo de 500 tablas y copia de 10 000 filas de la
primera tanda se invirtió en la segunda. Las dos tandas permiten verificar
integridad y acotar el heap observado a 150,9 MiB. Para atribuir diferencias de
tiempo quedan las pruebas con carga y latencia controladas y más repeticiones
alternas. [Primera 0.19.146](../build/qa-closure-019147/benchmark-0.19.146.log) ·
[Primera 0.19.147](../build/qa-closure-019147/benchmark-0.19.147.log) ·
[Segunda 0.19.147](../build/qa-closure-019147/benchmark-recheck-0.19.147.log) ·
[Segunda 0.19.146](../build/qa-closure-019147/benchmark-recheck-0.19.146.log)

## Primera línea base nativa · candidato local 0.19.134

Windows 11 build 26300, AMD Ryzen 7 5700U, 16 procesadores lógicos visibles, Java 17.0.20.1 con `-Xmx512m`, PostgreSQL 16.9 y JDBC 42.7.14 sobre TLS de loopback. Se usó un clúster temporal y una JVM sin la batería de pruebas en paralelo. Cada escenario usó tres ejecuciones de calentamiento y 20 muestras. La mediana y el p95 se calculan por rango más próximo. El heap de Java se muestreó cada 25 ms dentro de la serie.

| Escenario verificado | p50 | p95 | Pico de heap muestreado |
|---|---:|---:|---:|
| Catálogo FAST, 100 tablas con 3 columnas | 38,72 ms | 69,41 ms | 144,2 MiB |
| Catálogo FAST, 500 tablas con 3 columnas | 143,61 ms | 152,40 ms | 146,1 MiB |
| Copia de 10 000 filas a una tabla existente | 682,84 ms | 699,62 ms | 150,8 MiB |

El catálogo verifica número de tablas y columnas en cada lectura. FAST mide objetos y columnas con el alcance rápido. En la copia se mide la llamada de transferencia, incluido el commit. La preparación del destino y la comprobación por `EXCEPT` quedan fuera del cronómetro. Las 20 muestras de cada tamaño quedaron registradas en `build/qa-mantenimiento-019134/postgres-benchmark.log`.

Para repetir, compila `tests/com/nexodb/db/NativePostgresPerformanceProbe.java` con el JAR del candidato en el classpath y ejecuta `com.nexodb.db.NativePostgresPerformanceProbe <puerto> <raíz-temporal> <jdbc-jar>` con `-Xmx512m` y la contraseña efímera en `ADISDB_NATIVE_QA_PASSWORD`. El programa verifica el directorio de datos del servidor antes de crear los escenarios.

Quedan pendientes la comparación entre builds en un entorno equivalente, catálogos de 1 000 y 5 000 tablas, transferencias de 100 000 filas, pruebas de concurrencia y comparaciones con otros IDE.

## Primer corte Project Excellence

**0.19.132 · medición antes/después `NOT_RUN`.** Las pruebas de integración con 25 005 filas y 901 tarjetas ER verifican resultados y límites del escenario. Sus registros actuales carecen de series comparables de latencia y memoria.

| Flujo | Tamaños iniciales | Medición |
|---|---|---|
| Carga de catálogo y diagramas | 100, 500, 1 000 y 5 000 tablas sintéticas | Tiempo al primer nodo, p50/p95 hasta completar, pico de memoria y cancelación |
| Cuadrícula, comparación y transferencia | 10 000 y 100 000 filas, claves simples y compuestas | Tiempo a primera página, p95 de navegación, filas/s, memoria máxima, filas faltantes y duplicadas |
| Respaldo y restauración | Datos Unicode, binarios, índices, identidades y CHECK | Tiempo y tamaño de respaldo, tiempo de recuperación, verificación por filas y estructura |

Fija base, datos, índice, driver, hardware, SO, red, configuración, estado de caché y edición de cada producto. Verifica que ambos productos lean o escriban el mismo alcance y repite en frío y en caliente. Guarda muestras, cantidad de repeticiones, mediana, p95 y fallos. Usa `UNKNOWN` si falta licencia, servidor equivalente o una opción reproducible.
