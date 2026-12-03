# Informe de estado de AdisDB 0.19.118

**Corte:** 3 de diciembre de 2026  
**Estado:** cambios locales preparados; no se hizo `push`.  
**Fase:** sandbox local y real por motor para Database DevOps.

## Cambios implementados

- H2 y SQLite ejecutan migraciones en destinos temporales locales; el archivo SQLite se elimina al cerrar la validación.
- MySQL, MariaDB, PostgreSQL, SQL Server y Oracle preparan un proyecto Docker Compose temporal, una conexión JDBC separada y limpieza automática de volúmenes.
- Las credenciales se leen exclusivamente desde `labs/.env`; nunca se escriben en el artefacto, la evidencia ni el código.
- MongoDB no se ofrece para migraciones SQL porque utiliza un flujo documental distinto.
- La interfaz prepara automáticamente el Compose y credenciales locales en la primera ejecución; también muestra errores concretos cuando faltan Docker, una contraseña o el controlador.
- Si Docker falla durante el arranque, AdisDB elimina los recursos parciales antes de devolver el error.

## Cómo usarlo

1. Instala Docker Desktop para los motores Docker.
2. No necesitas crear manualmente `labs/.env`: AdisDB copia el Compose incluido y genera credenciales aleatorias en la carpeta privada de datos de usuario. También puedes proporcionar `ADISDB_LABS_DIR` si necesitas controlar la ubicación.
3. En Database DevOps, selecciona los cambios y pulsa **Diseñar migración**.
4. Pulsa **Validar sandbox**, elige la carpeta y luego **Ejecutar sandbox**.
5. Revisa las aserciones y la limpieza; solo después pulsa **Aprobar resultado**.

## Verificación realizada

- `SandboxProvidersTest`: OK para MySQL, MariaDB, PostgreSQL, SQL Server, Oracle, SQLite y rechazo correcto de MongoDB.
- `MigrationEnvironmentPolicyTest`: OK.
- `MigrationSandboxServiceTest`: OK contra H2 real en memoria; aislamiento, `verify.sql`, limpieza compensatoria y cancelación verificados.
- `MigrationApprovalServiceTest`: OK contra H2 real en memoria; aprobación válida y rechazo tras alterar `up.sql` verificados.
- Compilación dirigida con JDK 17 de los proveedores y la interfaz: OK.
- Paquete verificado con `tools/verify-release-artifacts.ps1`.
- Docker no está instalado en el entorno actual; no se declaran pruebas reales de servidor como aprobadas.

## Entrega

- Paquete de prueba regenerado: `dist/AdisDB-0.19.118-win64.zip` — 39.356.028 bytes.
- SHA-256: `221faa80e08b78d8575c9da593153d59b0ed580d056cd37dc6570be6f827ed00`.
- El ZIP incluye `app/labs/docker-compose.yml` y `app/labs/.env.example`.
- `tools/verify-release-artifacts.ps1`: OK; manifiesto, versión interna, configuración del lanzador y SHA-256 coinciden.
- No se hizo `push`.
