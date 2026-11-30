# Informe de estado de AdisDB 0.19.43

## Flujo de consultas hacia proyectos Git

- El menú Git incorpora **Guardar todas las consultas en el proyecto…**. Las pestañas SQL con contenido se convierten en archivos `.sql` del proyecto sin copiar y pegar.
- Las consultas que ya estaban dentro de la carpeta del proyecto conservan su ruta y quedan vinculadas a ella; las demás se importan en `consultas/` con nombres seguros y sin colisiones.
- Después de guardar, la pestaña conoce su archivo real. El siguiente `Ctrl+S` y los cambios posteriores se comportan como edición normal de ese archivo.
- La acción verifica conflictos con archivos modificados externamente y solicita confirmación antes de reemplazarlos.
- Los resultados, borradores privados, credenciales y tokens no se copian al repositorio. El borrador automático del editor continúa funcionando como recuperación local independiente.
- Una vez guardadas las consultas, el flujo es: revisar **Cambios Git**, preparar archivos, crear commit, cambiar rama, fusionar y enviar a GitHub.

## Alcance y pendientes

- El proyecto versiona scripts y definiciones reproducibles, no una conexión viva ni sus credenciales.
- Sigue pendiente crear automáticamente `.gitignore`, snapshots seguros del layout, migraciones/rollback a partir del diseñador visual, scripts de datos iniciales, comparación base-versus-repositorio y plantillas por motor.
- También quedan pendientes integración CI/CD y políticas avanzadas de secretos.
