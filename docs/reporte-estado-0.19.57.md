# AdisDB 0.19.57 — Contexto SQLite y catálogos por motor

- SQLite usa `main` como contexto lógico del archivo abierto; ya no intenta cambiarlo con `setCatalog`, que el controlador Xerial no soporta.
- Las consultas SQLite dejan de mostrar el falso error «la conexión no pudo cambiar a la base seleccionada».
- SQLite no presenta procedimientos, funciones ni eventos de servidor, y los metadatos no soportados se ignoran de forma segura.
- Se conservan los catálogos específicos añadidos para PostgreSQL y Oracle en la entrega anterior.

La compilación de escritorio se verificó correctamente. La validación contra servidores PostgreSQL, Oracle y MongoDB reales sigue pendiente de instancias, versiones y permisos concretos.
