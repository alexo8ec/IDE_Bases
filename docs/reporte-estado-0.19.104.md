# Informe de estado de AdisDB 0.19.104

**Corte documentado:** 1 de diciembre de 2026  
**Entrega:** copia de tablas multimotor con DDL portable y advertencias de compatibilidad  
**Estado:** compilación y paquete Windows generados localmente; publicación Git pendiente del usuario  
**Paquete:** `dist/AdisDB-0.19.104-win64.zip`  
**SHA-256:** `5cfee4e2164fceb16b3769c91d828bc37e4b03e94facefe4a94b810408e045ae`  
**Tamaño:** 39.769.028 bytes

## Cambios verificables

- La ventana **Copiar tabla a otra base** ya no reutiliza literalmente el tipo declarado por el motor de origen. Traduce tipos JDBC para MySQL/MariaDB, PostgreSQL, SQL Server, Oracle, SQLite y H2, incluyendo textos largos, binarios, temporales, booleanos, decimales y autoincrementos.
- Los defaults incompatibles con el destino se omiten de la sentencia `CREATE TABLE` y se muestran al usuario como advertencias al terminar. Esto evita errores como `Invalid default value for 'created_at'` al pasar fechas cero, `ON UPDATE`, `nextval(...)` o casts específicos de PostgreSQL.
- `CURRENT_TIMESTAMP` se convierte según el tipo y destino; una columna `DATE` usa `CURRENT_DATE` y SQL Server usa `SYSDATETIME()`/`CAST(GETDATE() AS DATE)` cuando corresponde.
- Se conserva la copia por lotes, el modo **Solo filas faltantes / reanudar** por clave primaria, el reemplazo opcional, la verificación posterior y la protección de la tabla de origen.
- El resultado de la copia informa destino, filas insertadas, filas omitidas y advertencias de portabilidad.
- `MigrationSandboxService` y el proveedor H2 aislado de la versión anterior permanecen disponibles para validar migraciones sin tocar la conexión real.

## Verificación ejecutada

- `build.ps1`: compilación correcta con JDK 17.
- `TableCopyDialectTest`: OK para longitudes, binarios PostgreSQL, defaults de fecha y omisión de fechas cero.
- `MigrationSandboxServiceTest` y `SandboxProvidersTest`: OK con H2 aislado.
- La batería completa de `test.ps1` pasó con el cambio de versión, incluida la prueba local del cliente IA con permiso de red local temporal; no se publicaron cambios automáticamente.

## Uso de la copia

1. Abre una tabla en el explorador de objetos y elige **Copiar tabla a otra base**.
2. Selecciona cualquier conexión abierta y la base/esquema de destino.
3. Decide si copias estructura, datos o ambos. Para reanudar, selecciona **Solo filas faltantes / reanudar** y usa una clave primaria.
4. Pulsa **Copiar tabla**. Si un default no es portable, la estructura se crea sin ese default y la ventana muestra exactamente qué columna se omitió.
5. Usa **Verificar copia** para comparar conteos y claves primarias.

## Limitaciones y pendientes

- La traducción cubre tipos JDBC comunes; tipos propietarios, geometrías, dominios, secuencias, particiones, índices, triggers y permisos requieren diseño específico posterior.
- MongoDB y Snowflake no se presentan como copia relacional completa; deben usar adaptadores de exportación/importación propios.
- Los laboratorios reales Docker/Testcontainers siguen pendientes de credenciales y ejecución controlada; no se declara evidencia real de servidor en esta entrega.
- El paquete y el manifiesto se generan localmente. El usuario debe revisar, hacer `git add`, commit y push.
