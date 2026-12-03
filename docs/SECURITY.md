# Seguridad — límites verificables

**Auditoría 0.19.118 (3 de diciembre de 2026):** no se hicieron pruebas contra bases reales ni push. La integridad de `approval.json` continúa basada en hashes; todavía no equivale a autenticidad firmada. Los laboratorios Docker siguen bloqueados sin runtime y la protección central de producción debe mantenerse como requisito antes de declarar 1.0.

SecretStore, perfiles, túneles SSH, TLS, host keys, licencias, descargas y auditoría se mantienen separados. Los mensajes y registros no deben contener contraseñas, tokens ni claves privadas.

Las operaciones destructivas pasan por confirmación y política de SQL. La validación de sandbox es fail-closed: una conexión no puede convertirse en sandbox cambiando solamente su etiqueta.

Pendiente: SBOM automatizado, análisis continuo de dependencias y firma pública de artefactos.
