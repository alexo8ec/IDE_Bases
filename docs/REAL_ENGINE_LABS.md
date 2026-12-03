# Laboratorios reales de motores

## Objetivo

Este laboratorio separa la evidencia de compatibilidad real de las pruebas H2. Cada
servicio usa una versión fijada, un puerto local distinto y credenciales exclusivas de
laboratorio. Ningún perfil de AdisDB de producción debe apuntar a estos puertos.

## Estado al corte 0.19.118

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
   docker compose --env-file labs/.env -f labs/docker-compose.yml --profile postgres ps
   ```

4. Crea en AdisDB un perfil local con el puerto publicado y el usuario de laboratorio.
   No reutilices perfiles guardados de producción.
5. Ejecuta primero lectura de catálogo y conexión. Después DDL, DML, cancelación,
   permisos restringidos y finalmente un artefacto del sandbox.
6. Registra versión real, driver, permisos, duración, resultado de cada aserción y
   evidencia de compensación. Si un servicio no arranca o no hay permisos, conserva
   `BLOCKED`; no lo conviertas en aprobado mediante H2.

## Criterio de sandbox

Un proveedor de laboratorio debe devolver `IsolationEvidence` con proveedor, `runId`,
`targetId` coincidente, aislamiento de red y credenciales separadas. `isolated=true` por sí
solo ya no es suficiente. La conexión de trabajo de AdisDB nunca debe entregarse a
`MigrationSandboxService` como destino de prueba.

## Próximo trabajo

- Añadir una variante opcional basada en Testcontainers para CI, sin incorporar credenciales al código.
- Crear usuarios de solo lectura, DML y DDL por motor mediante scripts de inicialización
  controlados.
- Ejecutar la matriz de catálogo, migraciones, compensación y cierre de recursos por versión.
- Adjuntar resultados reproducibles al informe de estado y al pipeline CI cuando el entorno
  de laboratorio esté disponible.
