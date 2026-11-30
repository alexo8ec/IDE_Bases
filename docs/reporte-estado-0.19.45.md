# AdisDB 0.19.45 — segunda capa Git y DevOps

## Implementado

- **Migraciones desde comparación visual:** Comparar esquemas → Guardar como migración crea el archivo `V<fecha>__descripcion.sql` y su compañero `.down.sql`. El rollback generado es conservador y deja comentadas las operaciones que requieren revisión.
- **Migraciones manuales reversibles:** Nueva migración crea automáticamente el archivo principal y el `.down.sql` para completarlo antes de aplicar.
- **Seeds:** Comparar datos permite guardar la sincronización de las tablas seleccionadas como seed SQL, con encabezado de origen, destino y advertencias de revisión.
- **Panel unificado:** Los proyectos tienen la pestaña **Cambios base + archivos**, que resume estado Git, migraciones, seeds y rollbacks, y enlaza la comparación de catálogo.
- **CI/CD y secretos externos:** El workflow generado declara `ADISDB_DB_URL`, `ADISDB_DB_USER` y `ADISDB_DB_PASSWORD` como secretos del proveedor; nunca escribe valores. Mantiene la validación de secretos y de scripts SQL.
- **Git LFS opcional:** Si `git lfs` está instalado, la automatización permite activarlo solo en el repositorio actual mediante `git lfs install --local` y seguimiento de ZIP, DB y BAK. Si no está instalado, informa sin alterar Git normal.
- **Prueba de automatización:** Se añadió una prueba de plantillas, snapshots y detector de secretos. La matriz de pruebas existente continúa cubriendo H2/SQLite y adaptadores por motor; los motores remotos requieren credenciales y permisos reales.

## Límites y pendientes

- El rollback automático no inventa DROP/ALTER destructivos: los deja comentados para evitar pérdida de datos.
- El seed se genera desde tablas seleccionadas en Comparar datos; la selección de filas individuales desde la cuadrícula queda pendiente.
- La comparación automática base ↔ repositorio todavía requiere convertir los DDL del proyecto en un catálogo normalizado; por ahora el panel unificado resume los activos y dirige a Comparar esquemas.
- El workflow CI/CD queda preparado para secretos, pero la conexión real al servidor debe definir un runner, driver y política de red por motor.
- Git LFS no se instala desde AdisDB; se necesita instalar el cliente con el sistema operativo y luego activar la opción.
- Las pruebas de SQL Server, MySQL/MariaDB, PostgreSQL y Oracle con permisos restringidos deben ejecutarse en entornos reales o contenedores de CI.
