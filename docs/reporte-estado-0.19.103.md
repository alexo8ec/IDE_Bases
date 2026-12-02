# Informe de estado de AdisDB 0.19.103

**Corte documentado:** 1 de diciembre de 2026  
**Entrega:** flujo visual de sandbox, protección de destinos y corrección de la carrera de pestañas Swing  
**Estado:** compilación y paquete Windows generados localmente; publicación Git pendiente del usuario  
**Paquete:** `dist/AdisDB-0.19.103-win64.zip`  
**SHA-256:** `1cbe517b4eb1919e48e0dafa83667f03bb5f5fa91355a8960947d06a8f5dde79`
**Tamaño:** 39.763.415 bytes

## Cambios verificables

- Database DevOps añade **Validar sandbox** al flujo de migración. Para sesiones H2 aprovisiona un destino H2 en memoria independiente; para motores sin proveedor configurado muestra por qué la ejecución queda bloqueada.
- `MigrationSandboxService` exige `isolated=true` más una `IsolationEvidence` verificable (proveedor, ejecución, destino, red y credenciales separadas) y rechaza también los entornos `production`, `prod` y `produccion`.
- `verify.sql` se valida por aserción: cada sentencia debe devolver evidencia; una sola aserción vacía bloquea la aprobación y queda registrada individualmente.
- La evidencia redacta contraseñas, tokens y credenciales de URLs JDBC antes de presentarlas o persistirlas.
- `SafeTabbedPane` y las pestañas de consulta en modo envolvente evitan la carrera de `BasicTabbedPaneUI` durante cambios de tema y recuperación del espacio de trabajo, sin mover la distribución de paneles.
- La ejecución del sandbox continúa siendo deliberadamente inyectable: H2 en memoria ya está conectado a la interfaz y Testcontainers queda preparado para los motores reales; la conexión de trabajo no se reutiliza y todo proveedor debe entregar evidencia verificable de aislamiento.
- Se añadió `labs/docker-compose.yml` con versiones fijadas para MySQL, MariaDB, PostgreSQL, SQL Server Developer, Oracle Free y MongoDB, además de `docs/REAL_ENGINE_LABS.md`. Todos los motores reales permanecen `BLOCKED` hasta ejecutar Docker con credenciales de laboratorio.

## Verificación ejecutada

- `build.ps1`: compilación correcta con JDK 17.
- `MigrationSandboxServiceTest`: OK con H2 en memoria real, incluyendo aplicación, verificación, limpieza compensatoria, cancelación, rechazo de destino no aislado, rechazo de producción y redacción de credenciales.
- `SandboxProvidersTest`: OK; el proveedor H2 de la interfaz crea un destino separado, entrega `IsolationEvidence` y cierra el `JdbcSession` propietario.
- `AppearanceTest`: OK sin el `NullPointerException` de `BasicTabbedPaneUI` observado en la versión anterior.
- La batería completa de `test.ps1` pasó después de estos cambios, incluyendo `PackagedVersionTest`, `AppearanceTest`, `DatabaseDevOpsPanelTest` y `MigrationSandboxServiceTest`; no aparecieron fallos ni el aviso `BasicTabbedPaneUI`.
- Laboratorios reales de MySQL/MariaDB, PostgreSQL, SQL Server y Oracle todavía no están declarados como evidencia de esta entrega.

## Cómo usar el laboratorio

1. Abre **Comparación → Database DevOps**, pulsa **Comparar ahora** y revisa la tabla de cambios.
2. Marca los objetos que quieras preparar y pulsa **Diseñar migración**. Revisa `up.sql`, `verify.sql`, `down.sql` y `metadata.json`.
3. Pulsa **Validar sandbox** y selecciona la carpeta de la migración. Si la conexión activa es H2, el proveedor aislado se prepara automáticamente.
4. Ejecuta el artefacto en segundo plano y revisa evidencia de destino, sentencias, aserciones, limpieza, huellas y advertencias. Para los demás motores, configura primero su proveedor Docker/Testcontainers.
5. Solo después de revisar esa evidencia se debe aplicar la migración en la conexión objetivo.

## Pendiente real

- Conectar proveedores de laboratorio reproducibles por motor y versión, sin usar perfiles de producción.
- Añadir validación de dependencias por objeto antes de ejecutar `up.sql`.
- Completar la matriz de DDL transaccional, datos, procedimientos, triggers, particiones y permisos restringidos.
- Integrar ejecución de laboratorio en CI/CD y documentar los comandos de cada motor.
- El paquete y el manifiesto están generados localmente; los nuevos archivos del laboratorio quedan para revisión, `git add`, commit y push del usuario.
