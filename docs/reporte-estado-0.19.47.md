# AdisDB 0.19.47 — Explorador visual por motor

## Implementado

- El explorador mantiene un árbol común, pero aplica una identidad visual por motor: MySQL, MariaDB, PostgreSQL, SQL Server, SQLite y MongoDB.
- Las conexiones muestran el logotipo del motor disponible en los recursos de AdisDB, tanto en la lista de conexiones como en el árbol.
- La cabecera del explorador identifica el motor activo y muestra su icono y extremo de conexión como ayuda contextual.
- Tablas, vistas, procedimientos, funciones, triggers, eventos, esquemas y categorías administrativas usan colores diferenciados por motor.
- Las categorías propias de SQL Server conservan la estructura tipo SSMS; el mismo sistema de iconos se aplica a seguridad, agente, replicación, almacenamiento y administración.
- Los iconos se dibujan como vectores escalables para que mantengan nitidez en macOS, Windows, Linux y en paneles redimensionados.

## Verificación

- La compilación de escritorio se completó correctamente con `build.ps1 -SkipTests`.
- La prueba visual recomendada es abrir una conexión de cada motor, actualizar **Objetos** y comprobar que el icono de la conexión y los grupos cambian con el motor activo.

## Pendiente

- Completar categorías nativas avanzadas de MongoDB y SQLite mediante sus exploradores especializados.
- Añadir iconos vectoriales específicos para objetos aún no modelados por `SchemaItem` (índices, claves, usuarios, roles, extensiones y mantenimiento) en el árbol JDBC principal.
- Ejecutar pruebas de integración contra versiones y permisos reales de cada motor; la compilación anterior no ejecutó la suite automática.
