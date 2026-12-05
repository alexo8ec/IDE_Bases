# Seguridad — límites verificables

**Corte 0.19.132.** El flujo de entrega reserva la escritura automatizada para después de verificar el candidato y la matriz de pruebas. El actualizador comprueba integridad mediante HTTPS, SHA-256, tamaño cuando está declarado, y que la versión sea posterior. Los metadatos firmados, la separación de claves y la protección de caducidad continúan pendientes. El canal actual en Git depende de que los cambios directos a `dist` se sometan al mismo control de entrega. [Publicación](RELEASE_CHECKLIST.md) · [Modelo de firma](signing.md)

Las operaciones masivas existentes revisan alcance y dependencias y el servicio vuelve a comparar el plan antes de ejecutar. El siguiente corte de Production Guardian debe registrar intención, destino, ambiente y confirmación y invalidar la autorización cuando cambie el alcance. Las vías de escritura del editor, diseñador, cuadrícula, importación, tareas, CLI e IA requieren cobertura explícita.

**Auditoría 0.19.118 (3 de diciembre de 2026):** no se hicieron pruebas contra bases reales ni push. La integridad de `approval.json` continúa basada en hashes; todavía no equivale a autenticidad firmada. Los laboratorios Docker siguen bloqueados sin runtime y la protección central de producción debe mantenerse como requisito antes de declarar 1.0.

SecretStore, perfiles, túneles SSH, TLS, host keys, licencias, descargas y auditoría se mantienen separados. Los mensajes y registros no deben contener contraseñas, tokens ni claves privadas.

Las operaciones destructivas pasan por confirmación y política de SQL. La validación de sandbox es fail-closed: una conexión no puede convertirse en sandbox cambiando solamente su etiqueta.

Pendiente: SBOM automatizado, análisis continuo de dependencias y firma pública de artefactos.
