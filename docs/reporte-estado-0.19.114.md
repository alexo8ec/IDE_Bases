# Informe de estado de AdisDB 0.19.114

**Corte:** 2 de diciembre de 2026  
**Estado:** compilación y paquete local verificados; no se hizo `push`.  
**Fase:** promoción DevOps con destino independiente y verificación de entrega.

## Cambios implementados

- `JdbcSession` mantiene un registro acotado de sesiones abiertas para que una revisión de migración pueda elegir una conexión destino real e independiente.
- `MigrationDeploymentDialog` muestra las sesiones JDBC abiertas, el motor, host y puerto del destino, además del ambiente (`laboratorio`, `staging` o `produccion`).
- `MigrationPanel` revalida el plan completo contra la conexión destino elegida antes de aplicar. Si la sesión se cerró, el motor no coincide, la aprobación es inválida o no quedan pendientes, la ejecución se detiene sin modificar el destino.
- La auditoría registra la conexión destino efectiva y el ambiente, sin guardar SQL, datos ni credenciales.
- `tools/verify-release-artifacts.ps1` fue corregido para validar el manifiesto STABLE versionado que realmente genera el actualizador. Comprueba versión, URL, SHA-256 del ZIP, `app/adisdb-version.txt` y la presencia del JAR principal.

## Verificación real realizada

- Compilación completa dirigida con JDK 17 de las 200 fuentes Java: OK en `build/classes-114`.
- JAR generado: `build/nexodb-studio-0.19.114.jar` (3.918.564 bytes).
- Compilación dirigida de `MigrationApprovalServiceTest`: OK en `build/test-classes-approval-114`; la ejecución fue terminada tras 15 segundos sin devolver control, por lo que no se declara pasada.
- ZIP comprobado: `dist/AdisDB-0.19.114-win64.zip`.
- El ZIP contiene `app/adisdb-version.txt`, `app/nexodb-studio.jar`, `NexoDB Studio.exe` y `app/NexoDB Studio.cfg`.
- El JAR dentro del ZIP contiene `JdbcSession.class`, `MigrationDeploymentDialog.class` y `MigrationPanel.class`.
- Verificador de publicación: OK (`tools/verify-release-artifacts.ps1`).

## Artefacto

- Tamaño: **39.810.914 bytes**.
- SHA-256: **`1a537b4053e6f71d4eed06a97e474a4a1cde9035b4ee5f50355fdc0e6b862893`**.
- Manifiesto: `dist/update-manifest.json` actualizado a `0.19.114`.

## Limitaciones y pendientes reales

- La selección independiente funciona con sesiones que ya estén abiertas en AdisDB; todavía falta guardar el vínculo persistente entre cada ambiente y un perfil de conexión.
- La prueba H2/JDBC de ejecución no se declara pasada si el entorno no devuelve su salida; la compilación de la prueba sí está verificada.
- Los laboratorios reales MySQL/MariaDB, PostgreSQL, SQL Server y Oracle siguen bloqueados hasta disponer de Docker/Testcontainers, controladores, versiones y credenciales aisladas.
- La firma pública Authenticode/Ed25519 del paquete requiere certificados legítimos; este artefacto es de prueba local.

## Siguiente tarea prioritaria

Persistir perfiles destino por ambiente, aplicar políticas de promoción y repetir la matriz real de laboratorios sin usar la conexión principal como sandbox.
