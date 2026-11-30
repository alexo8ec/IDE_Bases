# AdisDB 0.19.56 — Adaptadores específicos y SQLite estable

## Hecho en esta entrega

- PostgreSQL muestra categorías nativas de vistas materializadas, secuencias, tipos, dominios, tablas externas y extensiones.
- PostgreSQL carga triggers desde `pg_catalog` sin depender de `DatabaseMetaData`.
- Oracle muestra vistas materializadas, secuencias, packages, sinónimos, tipos y jobs usando vistas `ALL_*`, respetando el propietario y los permisos disponibles.
- Oracle carga triggers desde `ALL_TRIGGERS`.
- Los iconos del explorador diferencian también Oracle y sus objetos principales.
- SQLite deja de presentar procedimientos, funciones y eventos, porque no son objetos nativos del motor.
- Si un controlador JDBC declara una operación de metadatos como no soportada, el árbol queda vacío de forma segura en vez de mostrar un error bloqueante.

## Estado real de la fase

La fase 1 está avanzada para PostgreSQL y Oracle a nivel de catálogo JDBC/SQL nativo. MongoDB continúa separado correctamente como adaptador documental: la conexión Atlas SQL se mantiene por JDBC y el explorador Community usa el controlador nativo. Falta integrar ese explorador en el árbol principal y validar CRUD, agregaciones, Explain y permisos con instancias Mongo reales.

## Verificación

La compilación de escritorio terminó correctamente con Java 17. La verificación contra PostgreSQL, Oracle y MongoDB reales sigue pendiente de servidores, versiones y permisos proporcionados por el usuario; no se marca como `IMPLEMENTED` hasta ejecutar lectura, escritura autorizada, error de permiso y liberación de recursos en cada motor.
