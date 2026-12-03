# Informe de estado de AdisDB 0.19.116

**Corte:** 3 de diciembre de 2026  
**Estado:** cambios locales preparados; no se hizo `push`.  
**Fase:** políticas de promoción por ambiente para Database DevOps.

## Cambios implementados

- `MigrationEnvironmentPolicy` separa las reglas de `laboratorio`, `staging` y `produccion`.
- La revisión final bloquea perfiles marcados como solo lectura y sesiones JDBC que estén en modo solo lectura; no hace una escritura de prueba para detectar permisos.
- Producción exige que todas las migraciones pendientes protegidas tengan aprobación de sandbox y pide escribir `PRODUCCION` antes de habilitar Aplicar.
- La confirmación del ambiente y de la revisión SQL sigue siendo obligatoria para los tres ambientes.
- Si un ambiente ya está vinculado a un perfil, la conexión no puede cambiarse accidentalmente; hay que usar `Desvincular` y confirmar un nuevo destino.
- Se añadió `MigrationEnvironmentPolicyTest` para comprobar los bloqueos seguros y la normalización de `Producción`.

## Verificación

- Compilación dirigida con JDK 17 de la política y del diálogo: OK (`JAVAC_EXIT=0`).
- La prueba de contrato se compiló contra las clases de la aplicación: OK. Las pruebas H2/JDBC existentes siguen pendientes de ejecución interactiva porque el proceso no devolvió control en la sesión automatizada anterior.
- No se abrieron conexiones reales ni se modificaron bases de datos.
- La política local no sustituye los privilegios efectivos del servidor; los errores de `CREATE`, `ALTER`, `INSERT` u otras operaciones se siguen mostrando desde el motor.
- La comprobación del entorno no encontró `docker`; los laboratorios reales permanecen `BLOCKED` y no se fabricó evidencia de MySQL, MariaDB, PostgreSQL, SQL Server u Oracle.

## Pendiente real

- Ejecutar laboratorios reales MySQL/MariaDB, PostgreSQL, SQL Server y Oracle con versiones, drivers y permisos aislados.
- Añadir firma verificable del manifiesto y protección contra downgrade.
- Completar la paridad de transferencias y la interfaz CLI/MCP.

## Entrega

- Paquete generado y verificado: `dist/AdisDB-0.19.116-win64.zip`, 39.512.339 bytes, SHA-256 `ec4a25786c63a1edc905c5dfc4b65f2b5f97d4749f48c6542b4b105112a66732`.
- `tools/verify-release-artifacts.ps1` terminó correctamente para el manifiesto STABLE 0.19.116.
- No se hizo `push`; el usuario puede revisar el diff y publicar manualmente cuando lo autorice.
