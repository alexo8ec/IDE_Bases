# Informe de estado de AdisDB 0.19.103

**Corte documentado:** 1 de diciembre de 2026  
**Entrega:** flujo visual de sandbox, protección de destinos y corrección de la carrera de pestañas Swing  
**Estado:** compilación y paquete Windows generados localmente; publicación Git pendiente del usuario  
**Paquete:** `dist/AdisDB-0.19.103-win64.zip`  
**SHA-256:** `7002fb4d1e2d72ca0d9a5cff0220e7622b975a13f5b838304fe9b5818a0e17a8`  
**Tamaño:** 39.760.339 bytes

## Cambios verificables

- Database DevOps añade **Validar sandbox** al flujo de migración. Permite elegir la carpeta del artefacto y muestra por qué una ejecución queda bloqueada cuando no existe un proveedor aislado configurado.
- `MigrationSandboxService` sigue exigiendo `isolated=true` y ahora rechaza también los entornos `production`, `prod` y `produccion`.
- La evidencia redacta contraseñas, tokens y credenciales de URLs JDBC antes de presentarlas o persistirlas.
- `SafeTabbedPane` y las pestañas de consulta en modo envolvente evitan la carrera de `BasicTabbedPaneUI` durante cambios de tema y recuperación del espacio de trabajo, sin mover la distribución de paneles.
- La ejecución real del sandbox continúa siendo deliberadamente inyectable: H2 en memoria y Testcontainers son proveedores de laboratorio; la conexión de trabajo no se reutiliza.

## Verificación ejecutada

- `build.ps1`: compilación correcta con JDK 17.
- `MigrationSandboxServiceTest`: OK con H2 en memoria real, incluyendo aplicación, verificación, limpieza compensatoria, cancelación, rechazo de destino no aislado, rechazo de producción y redacción de credenciales.
- `AppearanceTest`: OK sin el `NullPointerException` de `BasicTabbedPaneUI` observado en la versión anterior.
- La batería completa de `test.ps1` de la base 0.19.102 pasó antes de estos cambios; las pruebas dirigidas posteriores también pasaron.
- Laboratorios reales de MySQL/MariaDB, PostgreSQL, SQL Server y Oracle todavía no están declarados como evidencia de esta entrega.

## Cómo usar el laboratorio

1. Abre **Comparación → Database DevOps**, pulsa **Comparar ahora** y revisa la tabla de cambios.
2. Marca los objetos que quieras preparar y pulsa **Diseñar migración**. Revisa `up.sql`, `verify.sql`, `down.sql` y `metadata.json`.
3. Pulsa **Validar sandbox** y selecciona la carpeta de la migración. En esta entrega la pantalla queda en modo revisión si no se ha inyectado un proveedor aislado.
4. Cuando exista un proveedor H2/Testcontainers, la misma pantalla ejecutará el artefacto en segundo plano, mostrará progreso y conservará evidencia de destino, sentencias, verificación, limpieza, huellas y advertencias.
5. Solo después de revisar esa evidencia se debe aplicar la migración en la conexión objetivo.

## Pendiente real

- Conectar proveedores de laboratorio reproducibles por motor y versión, sin usar perfiles de producción.
- Añadir aserciones de verificación individuales por objeto y validación de dependencias antes de ejecutar `up.sql`.
- Completar la matriz de DDL transaccional, datos, procedimientos, triggers, particiones y permisos restringidos.
- Integrar ejecución de laboratorio en CI/CD y documentar los comandos de cada motor.
- El paquete y el manifiesto no se han subido ni confirmado desde esta sesión; el usuario debe revisar, hacer `git add`, commit y push.
