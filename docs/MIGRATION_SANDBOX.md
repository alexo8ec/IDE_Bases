# Migration Sandbox

## Propósito

El sandbox ejecuta un artefacto de migración (`up.sql`, `verify.sql` y, opcionalmente,
`down.sql`) en una conexión que el llamador declara explícitamente como aislada. La
implementación no abre conexiones de producción ni reutiliza la conexión principal de la
interfaz. Si el destino no está marcado como aislado, la operación se rechaza antes de
ejecutar SQL.

La generación del artefacto crea comprobaciones de existencia para las tablas detectadas en
`CREATE TABLE`, usando el catálogo apropiado de MySQL/MariaDB, PostgreSQL, SQL Server,
Oracle, SQLite o H2. El sandbox exige que al menos una consulta de `verify.sql` devuelva
filas; una consulta ejecutada sin evidencia se marca como fallo y activa la limpieza si hay
`down.sql`.

La ejecución informa:

- motor, producto, versión, controlador y URL JDBC observados;
- cantidad de sentencias aplicadas, verificadas y compensadas;
- huellas estructurales JDBC antes y después;
- resultado de `verify.sql`, cancelación, advertencias y errores;
- clasificación de reversión: `COMPENSATING` cuando existe `down.sql` o `MANUAL` cuando no existe.

Cada fase comprueba cancelación y publica progreso. La conexión se usa dentro de una
transacción controlada, se intenta limpiar con `down.sql` cuando una fase falla y siempre se
restaura el modo transaccional antes de cerrar el destino.

## Evidencia disponible en 0.19.103

La prueba `MigrationSandboxServiceTest` abre un H2 en memoria real, aplica una tabla y un
registro, ejecuta `verify.sql`, ejecuta `down.sql`, compara la huella estructural y comprueba
que un destino no aislado y una cancelación se rechazan de forma segura. Esto es una prueba
de integración de H2; no simula una conexión de MySQL, MariaDB, PostgreSQL, SQL Server u
Oracle.

La huella es estructural (tablas y vistas visibles por JDBC), no una copia de datos. La
igualdad de huellas demuestra recuperación de la estructura observada, no que un script haya
restaurado cada valor ni que el motor soporte DDL transaccional. Para esa garantía todavía
se requieren laboratorios reales por motor, permisos y versiones.

## Uso previsto en Database DevOps

1. Seleccionar cambios en la tabla superior.
2. Diseñar la migración y revisar `up.sql`, `verify.sql`, `down.sql` y `metadata.json`.
3. Pulsar **Validar sandbox** y elegir la carpeta de la migración. La pantalla muestra el estado del laboratorio y la evidencia; en la compilación actual el botón de ejecución permanece bloqueado hasta que la aplicación reciba un proveedor aislado real (por ejemplo, H2 en memoria o Testcontainers).
4. En un laboratorio configurado, ejecutar el artefacto y revisar la evidencia: destino, sentencias, verificación, limpieza, huellas y advertencias.
5. Solo después aplicar la migración en la conexión objetivo.

El sandbox no aplica cambios a la conexión objetivo y no sustituye la revisión de riesgo,
permisos, copias de seguridad ni la confirmación del usuario. Los entornos identificados como
`production`, `prod` o `produccion` se rechazan incluso si una fábrica los marca como aislados.
Las URLs JDBC que llegan a la evidencia se redactan para no exponer contraseñas, tokens ni
claves incrustadas.

## Pendiente

- laboratorios reproducibles con MySQL/MariaDB, PostgreSQL, SQL Server y Oracle reales;
- validación específica de datos, procedimientos, triggers, particiones y extensiones;
- clasificación de DDL transaccional por versión y capacidades reales del servidor;
- integración visual del diálogo de evidencia en el flujo de diseño de migraciones.
