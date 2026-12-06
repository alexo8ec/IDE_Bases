# Laboratorios reales de motores

## Objetivo

Este laboratorio separa la evidencia de compatibilidad real de las pruebas H2. Cada
servicio usa una versión fijada, un puerto asignado en `127.0.0.1` y credenciales exclusivas de
laboratorio. Ningún perfil de AdisDB de producción debe apuntar a estos puertos.

## Corte 0.19.138 · cierre de la fase 3

La revisión `37335ac` aprobó los cinco proveedores Docker en GitHub Actions.
Cada proveedor creó un destino aislado, ejecutó `up.sql`, comprobó `verify.sql`,
rechazó una verificación vacía y recuperó la huella estructural inicial con
`down.sql`. SQLite y H2 conservan sus pruebas con destinos temporales.

| Motor | Evidencia adicional |
|---|---|
| MySQL y MariaDB | Aplicación, verificación y compensación aprobadas en sus contenedores independientes. |
| PostgreSQL 16.4 | El laboratorio abrió el motor con el controlador fijado. También probó una función traducida, un índice funcional filtrado con columna incluida y una restricción CHECK. [Registro PostgreSQL](https://github.com/alexo8ec/IDE_Bases/actions/runs/47692548566/job/146220289663) |
| SQL Server 2022 | Índice filtrado, restricción CHECK y restauración lógica con comprobación de datos. |
| Oracle Free 23.5 | Huellas del esquema con igualdad tras la compensación. Se exportó una fila de prueba y se restauró en un segundo contenedor. El ensayo confirmó Unicode, RAW(16), valor predeterminado y rechazo de clave primaria duplicada. [Registro Oracle](https://github.com/alexo8ec/IDE_Bases/actions/runs/47692548566/job/146220289635) |

La matriz de permisos por motor y la promoción por ambiente permanecen en sus fases de
seguridad y DevOps. [Ejecución completa](https://github.com/alexo8ec/IDE_Bases/actions/runs/47692548566)

## Corte histórico 0.19.132 · matriz nativa remota

| Motor y versión | Evidencia |
|---|---|
| MySQL 8.4.3 | Migración, verificación, aserción vacía rechazada y compensación aprobadas |
| MariaDB 11.4.3 | Migración, verificación, aserción vacía rechazada y compensación aprobadas |
| PostgreSQL 16.4 | Migración y compensación, traducción de función, índice funcional filtrado con columnas incluidas y CHECK |
| SQL Server 16.00.4145 | Migración y compensación, índice filtrado con columnas incluidas, CHECK y restauración del respaldo lógico |
| Oracle Free 23.5 | Migración y SQL de compensación ejecutados. Huella fallida al examinar un objeto interno ajeno al esquema. El ajuste del alcance pasó el contrato local. El respaldo/restauración requiere volver a ejecutar el laboratorio |
| SQLite y H2 | Pruebas de integración locales en archivo temporal y memoria respectivamente |
| MongoDB | Fuera de la matriz de migraciones SQL. La prueba contra MongoDB real sigue pendiente |

[Resultados de CI de f785713](https://github.com/alexo8ec/IDE_Bases/actions/runs/47424698752). La falta de Docker bloquea la repetición nativa en el equipo Windows local.

## Estado histórico al corte 0.19.118

La ejecución de esta auditoría volvió a detectar el mismo bloqueo: no existe `docker`/daemon disponible. Se verificó que el build puede trasladarse a una carpeta aislada, pero eso no sustituye el runtime necesario para iniciar los motores.

Los proveedores de la aplicación ya están integrados. La comprobación de esta entrega no encontró el ejecutable `docker` en el entorno de compilación; por eso la ejecución de contenedores sigue `BLOCKED` aquí. No se usaron credenciales de producción.

| Motor | Imagen fijada | Perfil Compose | Estado |
|---|---|---|---|
| MySQL | `mysql:8.4.3` | `mysql` | BLOCKED: Docker no está instalado/disponible en esta sesión; credenciales no verificadas |
| MariaDB | `mariadb:11.4.3` | `mariadb` | BLOCKED: Docker no está instalado/disponible en esta sesión; credenciales no verificadas |
| PostgreSQL | `postgres:16.4` | `postgres` | BLOCKED: Docker no está instalado/disponible en esta sesión; credenciales no verificadas |
| SQL Server | `2022-CU15-ubuntu-22.04` | `sqlserver` | BLOCKED: imagen pesada/licencia y Docker no verificados |
| Oracle Free | `23.5-slim` | `oracle` | BLOCKED: recursos/licencia y Docker no verificados |
| MongoDB | `mongo:8.0.3` | `mongo` | BLOCKED: Docker no está instalado/disponible en esta sesión; credenciales no verificadas |
| SQLite | controlador local | — | CONTRACT_TESTED; requiere matriz de archivos reales |
| H2 | `build/h2-test.jar` | — | INTEGRATION_TESTED; no sustituye un motor de producción |

## Avance posterior a 0.19.120

El laboratorio nativo temporal de **MariaDB 10.4.32 con JDBC 4.0.0** pasó la prueba de
compensación de DDL parcial y el rechazo de una columna que quedó después de `down.sql`.
La cancelación después del primer `CREATE TABLE` detuvo el `INSERT` siguiente, ejecutó
`down.sql` y cerró la conexión y los recursos de la prueba. Una segunda conexión
confirmó que la tabla quedó eliminada.

| Cuenta de laboratorio | Permitido y comprobado | Denegado y comprobado |
|---|---|---|
| Lectura | `SELECT` | `INSERT`, `CREATE TABLE` |
| Datos | `SELECT`, `INSERT`, `UPDATE`, `DELETE` y reversión de una transacción | `ALTER TABLE` |
| Estructura | `SELECT`, `CREATE TABLE`, `ALTER TABLE`, `DROP TABLE` | `INSERT` |

Las tres cuentas ejecutaron el mismo artefacto real mediante el sandbox. Las cuentas de
lectura y datos fueron rechazadas antes de aplicar sentencias. La cuenta de estructura
completó `up.sql`, `verify.sql` y `down.sql` y recuperó la huella inicial.

Esta evidencia corresponde al servicio de migración con MariaDB local. El proveedor Docker
y la matriz de roles de MariaDB 11.4.3 siguen pendientes.

## Verificación nativa de 0.19.126

En MariaDB 12.3.3 con Connector/J 4.0.0 y un directorio de datos desechable se
verificó el rechazo de duplicados por prefijo, una clave foránea de la tabla copiada
y el resultado de un procedimiento remapeado a la base de destino. También se repitieron
las pruebas de cancelación, compensación y privilegios limitados del servicio de migraciones.
`tools/test-sql-transfer.ps1` incluye la nueva prueba nativa de transferencia.

Para repetir el caso nativo, compila las pruebas y ejecuta
`com.nexodb.db.MigrationSandboxServiceTest --mariadb-fixture <puerto>` con el controlador
MariaDB en el classpath. Usa una instancia desechable que escuche solo en loopback, con
un puerto distinto de 3306 y el usuario `root` de esa instancia. La prueba crea y elimina
un catálogo y tres cuentas con nombres aleatorios.

## Preparación local

1. Instala Docker Desktop y confirma que el daemon esté activo.
2. AdisDB prepara automáticamente una copia privada de `docker-compose.yml` y genera
   `labs/.env` en `%LOCALAPPDATA%\\AdisDB\\labs`. Para una ubicación controlada, define
   `ADISDB_LABS_DIR`; el archivo `.env` nunca debe entrar en Git.
3. También puedes levantar un solo motor manualmente para inspeccionarlo, por ejemplo:

   ```text
   docker compose --env-file labs/.env -f labs/docker-compose.yml --profile postgres up -d
   docker compose --env-file labs/.env -f labs/docker-compose.yml --profile postgres port postgres 5432
   ```

4. Crea en AdisDB un perfil local con el puerto publicado y el usuario de laboratorio.
   No reutilices perfiles guardados de producción.
5. Ejecuta primero lectura de catálogo y conexión. Después DDL, DML, cancelación,
   permisos restringidos y finalmente un artefacto del sandbox.
6. Registra versión real, driver, permisos, duración, resultado de cada aserción y
   evidencia de compensación. Si un servicio no arranca o no hay permisos, conserva
   `BLOCKED`; no lo conviertas en aprobado mediante H2.

## Criterio de sandbox

Desde 0.19.124, AdisDB usa la plantilla dentro del JAR para la ejecución integrada.
`ADISDB_LABS_DIR` define dónde se guardan las credenciales y los archivos del laboratorio.
El flujo manual **Verificar laboratorios SQL** ejecuta un caso con verificación válida y
otro que debe fallar y recuperar la estructura inicial. También se puede repetir con
`com.nexodb.db.SandboxProvidersTest --docker POSTGRESQL` y el JAR de AdisDB en el
classpath. Este flujo requiere Docker local con contenedores Linux y acceso a las imágenes.

Un proveedor de laboratorio debe devolver `IsolationEvidence` con proveedor, `runId`,
`targetId` coincidente, aislamiento de red y credenciales separadas. `isolated=true` por sí
solo ya no es suficiente. La conexión de trabajo de AdisDB nunca debe entregarse a
`MigrationSandboxService` como destino de prueba.

## Casos nativos de 0.19.127

El flujo manual **Verificar laboratorios SQL** añade casos para PostgreSQL y SQL Server a la revisión de migración y compensación. Los casos crean un límite CHECK y un índice único filtrado con una columna incluida, verifican que las filas válidas se conservan y que el destino rechaza duplicados y valores fuera del límite. PostgreSQL prueba además una clave funcional con lower.

Se intentó el comando de laboratorio para MySQL, MariaDB, PostgreSQL, SQL Server y Oracle. Los cinco motores se detuvieron en la comprobación de Docker. El equipo de compilación Windows carece de Docker y WSL.

Las pruebas fuera de Docker pasaron con SQLite y H2. MariaDB 12.3.3, ejecutado con un directorio de datos desechable, rechazó valores fuera de CHECK y ejecutó dos rutinas transferidas que dirigían el SQL literal a la base de destino mediante PREPARE y EXECUTE IMMEDIATE.

## Restauración y promoción en 0.19.128

Se probó PostgreSQL 16.9 portátil en un puerto local asignado para el ensayo. La [prueba de integración](../tests/com/nexodb/db/NativePostgresRestoreTest.java) comprueba el directorio de datos temporal antes de crear las bases de origen, restauración y staging. El respaldo de AdisDB pasó la ida y vuelta con identidades, CHECK, clave foránea, un índice único de expresión con filtro y una columna incluida, datos Unicode y binarios y vistas dependientes. El ensayo de promoción autenticó el servidor con TLS, comprobó verify.sql y confirmó la reversión ante una aserción sin filas.

SQL Server LocalDB 17.0.4025.3 validó el SQL de índices filtrados, las opciones SET necesarias, identidad, Unicode, binarios y CHECK. El flujo Docker conserva un ensayo de respaldo y restauración a otra base por JDBC. MariaDB 12.3.3 pasó también el circuito de respaldo lógico y la importación de un volcado de su herramienta nativa. La versión y el alcance de cada prueba figuran en el [estado de implementación](../IMPLEMENTATION_STATUS.md).

## Próximo trabajo

- Añadir una variante opcional basada en Testcontainers para CI, sin incorporar credenciales al código.
- Crear usuarios de solo lectura, DML y DDL por motor mediante scripts de inicialización
  controlados.
- Ejecutar la matriz de catálogo, migraciones, compensación y cierre de recursos por versión.
- Adjuntar resultados reproducibles al informe de estado y al pipeline CI cuando el entorno
  de laboratorio esté disponible.
