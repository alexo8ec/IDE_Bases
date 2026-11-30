# AdisDB 0.19.58 — Conexiones agrupadas por motor

- El explorador agrupa las conexiones por motor: `MySQL (2)`, `SQLite (3)`, `PostgreSQL (1)`, etc.
- Cada grupo usa el icono del motor y contiene únicamente sus conexiones; los perfiles siguen siendo independientes.
- Los grupos se crean y eliminan automáticamente al conectar o desconectar, y el contador refleja las sesiones reales.
- La búsqueda, selección de sesión, carga diferida y cierre siguen trabajando sobre la conexión concreta, no sobre el grupo visual.

La compilación de escritorio se verificó correctamente. La prueba visual final debe hacerse abriendo dos perfiles del mismo motor y comprobando que el grupo conserva ambos nodos y permite activar cada uno.
