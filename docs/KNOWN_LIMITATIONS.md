# Limitaciones conocidas

- Docker no está disponible en el entorno de compilación; los laboratorios reales permanecen `BLOCKED`.
- El intercambio seguro está implementado para MySQL/MariaDB, PostgreSQL, Oracle, SQLite y H2; SQL Server y motores genéricos rechazan el reemplazo hasta contar con una estrategia verificada.
- La copia relacional no cubre completamente rutinas, eventos, particiones, permisos ni tipos propietarios.
- La comparación FULL por hashes, CLI/MCP de escritura y la inteligencia contextual de Vicky siguen pendientes.
