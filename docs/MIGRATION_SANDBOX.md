# Migration Sandbox

## Propósito

El sandbox ejecuta un artefacto de migración (`up.sql`, `verify.sql` y, opcionalmente,
`down.sql`) en un destino proporcionado por un laboratorio. La implementación no abre
conexiones de producción ni reutiliza la conexión principal de la interfaz. Además de la
marca de aislamiento, el proveedor debe presentar una prueba con proveedor, identificador
de ejecución, identificador de destino, aislamiento de red y credenciales separadas; una
bandera aislada sin esa evidencia se rechaza antes de ejecutar SQL.

La generación del artefacto crea comprobaciones de existencia para las tablas detectadas en
`CREATE TABLE`, usando el catálogo apropiado de MySQL/MariaDB, PostgreSQL, SQL Server,
Oracle, SQLite o H2. Cada sentencia de `verify.sql` se trata como una aserción independiente
y debe devolver al menos una fila de evidencia. Si una sola aserción queda vacía, la
aprobación se bloquea y se activa la limpieza si hay `down.sql`.

La ejecución informa:

- motor, producto, versión, controlador y URL JDBC observados;
- cantidad de sentencias aplicadas, verificadas y compensadas;
- huellas estructurales JDBC antes y después;
- resultado individual de cada aserción de `verify.sql`, cancelación, advertencias y errores;
- clasificación de reversión: `COMPENSATING` cuando existe `down.sql` o `MANUAL` cuando no existe.
- prueba de aislamiento utilizada y su identificador de ejecución, sin incluir credenciales.

Cada fase comprueba cancelación y publica progreso. Si una sentencia de `up.sql` se
ejecuta y una posterior falla o se cancela, el sandbox conserva el número de sentencias
ejecutadas e intenta aplicar `down.sql`. Así puede compensar DDL que el motor haya
confirmado automáticamente. El proveedor cierra el destino incluso si falla la
preparación o la ejecución. Un fallo de cierre impide la aprobación.

## Evidencia del cambio en desarrollo

En la etapa 0, el laboratorio Oracle calcula ambas huellas sobre el esquema inicial de la sesión aislada. Se excluye el catálogo de otros propietarios y se mantiene el fallo cuando faltan las columnas de un objeto propio. El contrato local cubre defaults, cambios residuales y columnas inaccesibles. Falta la repetición con Oracle Free 23.5. [Pruebas por motor](REAL_ENGINE_LABS.md)

El proveedor SQLite fue corregido para crear el archivo temporal antes de abrir JDBC; `SandboxProvidersTest` confirma conexión, `SELECT 1` y limpieza del destino. H2 continúa siendo evidencia exclusiva de H2 y no de los motores Docker.

La prueba `MigrationSandboxServiceTest` cubre el flujo en H2 y permite repetir los casos
de compensación parcial y cambio residual de columna en una instancia MariaDB aislada.
`SandboxProvidersTest` cubre una migración completa con el proveedor de archivo SQLite.

La huella incluye tablas, vistas y sus columnas observadas por JDBC. Si existe
`down.sql`, la aprobación exige que ambas huellas estén disponibles y coincidan. Este
alcance cubre tipos, tamaño, nulabilidad y valores por defecto de columnas. La
verificación de filas, índices, restricciones, permisos y rutinas sigue pendiente.

## Uso previsto en Database DevOps

1. Seleccionar cambios en la tabla superior.
2. Diseñar la migración y revisar `up.sql`, `verify.sql`, `down.sql` y `metadata.json`.
3. Pulsar **Validar sandbox** y elegir la carpeta de la migración. Para una conexión H2, AdisDB aprovisiona automáticamente un destino H2 en memoria independiente y descarga el controlador fijado si aún no está disponible.
4. En un laboratorio configurado, ejecutar el artefacto y revisar la evidencia: destino, sentencias, verificación, limpieza, huellas y advertencias. SQLite usa un archivo temporal; MySQL/MariaDB, PostgreSQL, SQL Server y Oracle se preparan mediante Docker Compose cuando `docker` y `labs/.env` están disponibles. MongoDB permanece fuera de este flujo porque el artefacto es SQL.
5. Solo después aplicar la migración en la conexión objetivo.

El sandbox no aplica cambios a la conexión objetivo y no sustituye la revisión de riesgo,
permisos, copias de seguridad ni la confirmación del usuario. Los entornos identificados como
`production`, `prod` o `produccion` se rechazan incluso si una fábrica los marca como aislados.
Las URLs JDBC que llegan a la evidencia se redactan para no exponer contraseñas, tokens ni
claves incrustadas.

## Pendiente

- repetir Oracle Free tras ajustar la huella y ampliar la matriz de permisos y versiones de los cuatro motores que ya pasaron;
- validación específica de datos, procedimientos, triggers, particiones y extensiones;
- clasificación de DDL transaccional por versión y capacidades reales del servidor;
- integración visual del diálogo de evidencia en el flujo de diseño de migraciones.
