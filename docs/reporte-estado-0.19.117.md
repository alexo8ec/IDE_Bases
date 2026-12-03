# Informe de estado de AdisDB 0.19.117

**Corte:** 3 de diciembre de 2026  
**Estado:** cambios locales preparados; no se hizo `push`.  
**Fase:** sandbox real por motor para Database DevOps.

## Cambios implementados

- `SandboxProviders` crea laboratorios temporales para MySQL, MariaDB, PostgreSQL, SQL Server y Oracle con el Compose fijado en `labs/docker-compose.yml`.
- Cada ejecución usa un proyecto Compose, volúmenes, usuario y contraseña de laboratorio separados de la conexión seleccionada en AdisDB.
- El proveedor espera el estado saludable del servicio, abre una sesión JDBC independiente y entrega evidencia verificable de aislamiento a `MigrationSandboxService`.
- Al cerrar la validación, se eliminan el contenedor, la red y los volúmenes del proyecto temporal, incluso cuando la migración falla.
- La pantalla ya no presenta el proveedor como inexistente: muestra instrucciones y errores concretos si faltan Docker, `labs/.env` o la variable de contraseña del motor.
- MongoDB no se habilita para este flujo porque los artefactos generados son migraciones SQL.

## Cómo prepararlo

1. Instala Docker Desktop y confirma que el daemon esté activo.
2. Copia `labs/.env.example` a `labs/.env`.
3. Cambia todas las contraseñas por valores exclusivos del laboratorio; `.env` no debe entrar en Git.
4. En Database DevOps, diseña la migración y pulsa **Validar sandbox** → **Ejecutar sandbox**.
5. Revisa la evidencia y pulsa **Aprobar resultado** solo después de que las aserciones y la limpieza indiquen OK.

## Verificación realizada

- `SandboxProvidersTest`: OK; se seleccionan los cinco proveedores sin arrancar contenedores.
- Compilación dirigida de `SandboxProviders`, `DatabaseDevOpsPanel` y `MigrationSandboxDialog` con JDK 17: OK.
- La comprobación del host no encontró el ejecutable `docker`; no se declaran pruebas reales de servidor como aprobadas.
- No se usaron credenciales reales ni se modificaron bases de datos.

## Pendiente real

- Ejecutar la matriz por motor, versión, edición y permisos cuando Docker y las credenciales aisladas estén disponibles.
- Añadir usuarios de laboratorio con permisos solo lectura, DML y DDL para distinguir fallos de privilegios.
- Verificar drivers descargados, healthchecks, rollback y cierre de recursos en cada versión soportada.

## Entrega

- Paquete generado: `dist/AdisDB-0.19.117-win64.zip`, 39.521.109 bytes, SHA-256 `24c71f74753522b8166a92143ef09aedb612d45c9f1742b08c178b051f6285e`.
- `tools/verify-release-artifacts.ps1`: OK; SHA-256 y manifiesto se registran en `dist/publication-report.json` y `dist/update-manifest.json`.
- El ZIP incluye `app/labs/docker-compose.yml` y `app/labs/.env.example` para preparar el sandbox desde la instalación portable.
- No se hizo `push`.
