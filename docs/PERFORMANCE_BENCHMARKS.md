# Benchmarks reproducibles

No se inventan cifras. Cada benchmark debe registrar hardware, motor, versión, driver, latencia, cantidad de objetos/filas, duración, memoria máxima, errores y resultado de verificación.

El repositorio ya dispone de mediciones de consultas y operaciones en segundo plano. Los catálogos de 100/500/1.000/5.000 tablas y las transferencias de 10.000+ filas requieren laboratorios con motores reales disponibles.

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
