# Seguridad — límites verificables

SecretStore, perfiles, túneles SSH, TLS, host keys, licencias, descargas y auditoría se mantienen separados. Los mensajes y registros no deben contener contraseñas, tokens ni claves privadas.

Las operaciones destructivas pasan por confirmación y política de SQL. La validación de sandbox es fail-closed: una conexión no puede convertirse en sandbox cambiando solamente su etiqueta.

Pendiente: SBOM automatizado, análisis continuo de dependencias y firma pública de artefactos.
