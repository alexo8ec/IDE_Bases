# Informe de estado de AdisDB 0.19.42

## Contexto de base de datos y edición de datos

- La base visible en el selector SQL ahora se vuelve a aplicar a la conexión JDBC inmediatamente antes de ejecutar una consulta. Esto evita que una pestaña muestre `info_dp_prueba` mientras el controlador todavía usa, por ejemplo, `aitrol_db_4`.
- Al cambiar una base desde el árbol o desde el selector se verifica el catálogo real; si el controlador MySQL/MariaDB no respeta `setCatalog`, AdisDB ejecuta un `USE` seguro con el identificador citado.
- Si el controlador no puede confirmar el cambio, la operación se detiene con un mensaje que indica la base solicitada y la base realmente activa, en lugar de ejecutar contra otra base.
- Guardar, guardar automático, recargar y paginar resultados editables vuelven a validar el catálogo de la tabla de origen antes de modificar o leer datos.
- Las filas nuevas comienzan con el marcador SQL `(DEFAULT)`. Las columnas que el usuario no toca se omiten del `INSERT`, por lo que se respetan `DEFAULT`, identidad/autoincremento, timestamps y valores generados por el motor. El botón `NULL` sigue permitiendo solicitar explícitamente `NULL`.

## Verificación

- La compilación de escritorio 0.19.42 terminó correctamente.
- La selección de base se aplica tanto por interacción del usuario como cuando una herramienta abre una base programáticamente, incluso si el combo ya mostraba ese nombre y no emitía un evento.
- La corrección cubre MySQL, MariaDB y SQL Server sin cambiar la semántica de PostgreSQL, SQLite, Oracle, H2 o MongoDB.

## Pendiente

1. Pruebas de integración automatizadas contra instancias reales de cada motor para validar permisos, catálogos y valores por defecto específicos de versión.
2. Mostrar en la barra de estado la base confirmada por JDBC después de cada cambio y ofrecer una acción de “volver a sincronizar” cuando un servidor cambia el catálogo por fuera de AdisDB.
3. Completar diseñadores visuales avanzados, planes gráficos, administración de jobs/agentes, seguridad, backups, replicación y migración multimotor descritos en la matriz de capacidades.
