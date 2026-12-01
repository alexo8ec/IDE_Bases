# Informe de estado de AdisDB 0.19.83

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilación local preparada para Windows; publicación remota pendiente de confirmación  
**Paquete previsto:** `dist/AdisDB-0.19.83-win64.zip`

## Cambios verificables de esta entrega

- `MetadataCatalog.EngineIdentity` registra de forma normalizada el usuario de la conexión, producto, versión, controlador y edición detectable para SQL Server.
- Cada snapshot conserva un `PermissionSnapshot` con lectura de catálogo, lectura de objetos y escritura en estados `GRANTED`, `DENIED` o `UNKNOWN`.
- Las observaciones de permisos son no destructivas: no se ejecuta una escritura para adivinar privilegios. Una conexión configurada como solo lectura informa escritura `DENIED`; una conexión editable informa `UNKNOWN` hasta contar con una prueba autorizada por motor.
- El constructor anterior de `EngineIdentity` se mantiene para no romper integraciones existentes.
- Las mejoras anteriores de consultas, paginación, edición segura, diagramas grandes, comparación de tres vías y Database DevOps se conservan.

## Verificación realizada

- `build.ps1`: compilación completa correcta con JDK 17.
- `MetadataCatalogTest`: correcto; valida usuario, permisos observados, capacidades, huella e inmutabilidad.
- La batería completa debe repetirse con el JDK 17 seleccionado explícitamente; el alias de Java 8 del sistema no es el runtime de verificación del proyecto.
- La prueba integral anterior avanzó hasta `QueryGridIntegrationTest`, donde Windows rechazó el acceso al portapapeles del sistema (`cannot open system clipboard`). Debe repetirse con el portapapeles disponible; no se presenta ese bloqueo del entorno como fallo funcional del catálogo.

## Limitaciones conocidas

- La edición solo se puede detectar cuando el texto de versión JDBC la expone, actualmente con reconocimiento de ediciones comunes de SQL Server.
- La escritura no se prueba automáticamente para evitar mutar datos. La matriz real por versión, edición y permisos de cada motor sigue pendiente.
- Las dependencias derivadas de vistas, procedimientos y funciones todavía no forman parte del snapshot normalizado.

## Artefactos

La versión se fija en `VERSION` como `0.19.83`. El empaquetado generó `dist/AdisDB-0.19.83-win64.zip` y actualizó `dist/update-manifest.json`. El SHA-256 local es `b79955637685291dbb290448b3947d49b92cecf7b639bb91f5adecf0907f7f24`. No se declara publicación en GitHub hasta comprobar el remoto y descargar el manifiesto desde allí.

## Pendientes principales

1. Ejecutar la matriz real por versión, edición y permisos para cada motor.
2. Completar adaptadores avanzados de PostgreSQL, Oracle y MongoDB.
3. Terminar la confirmación de migraciones con despliegues controlados por ambiente.
4. Completar sandbox de `verify.sql`, CLI/MCP y CI/CD real.
5. Ejecutar pruebas gráficas de actualización, licencia, notificaciones y diagramas de más de 500 tablas.
