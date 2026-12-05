# Arquitectura del núcleo de AdisDB

## Capas existentes

| Capa | Implementación actual | Responsabilidad |
|---|---|---|
| Conexión | `com.nexodb.db.JdbcSession`, `JdbcDatabaseContext` | Sesión JDBC, perfil, selección de catálogo y estado de conexión |
| Metadatos | `SchemaMetadataReader`, `MetadataCatalog`, `MetadataDependencyReader` | Lectura normalizada, relaciones, dependencias, permisos observados y huellas |
| Adaptadores | `DatabaseAdapter`, `JdbcDatabaseAdapter`, `DatabaseAdapters`, `PostgresSupport`, `MongoCatalogSupport` y servicios específicos en `com.nexodb.db` | Frontera común para catálogo/identidad/administración; diferencias de dialecto y capacidades por motor |
| Consulta | `QueryPanel`, `SqlEditorPane`, `QueryResultPanel`, `QueryEditSupport` | Editor, ejecución, resultados, edición y cancelación |
| DevOps | `DatabaseDevOpsPanel`, `ThreeWayReviewPanel`, `ThreeWaySchemaDiff`, `SchemaRepositoryReader` | Comparación, selección de cambios y revisión de migraciones |
| Proyecto | `SqlProjectService`, `GitProjectAutomation` | Archivos SQL, repositorios y automatización revisable |
| Seguridad | `SecretStore`, `Confirmations`, auditoría local | Secretos, confirmaciones y trazabilidad |
| Distribución | `UpdateService`, manifiestos y `package.ps1` | Actualización, hashes y artefactos reproducibles |
| UI | `MainFrame` y paneles Swing/FlatLaf | Composición visual; no debe contener reglas de catálogo o migración |

## Contrato del catálogo

`MetadataCatalog.Snapshot` es inmutable y contiene identidad del motor, permisos observados, objetos, relaciones, dependencias, capacidades, advertencias y huella SHA-256. `ReadOptions` distingue `FAST`, `ADAPTIVE`, `FULL`, `INCREMENTAL`, `ON_DEMAND` y `SNAPSHOT` como intención de lectura.

`Snapshot.capabilities()` solo contiene capacidades observadas en el catálogo y la lectura de dependencias. `Snapshot.supportedCapabilities()` devuelve la matriz teórica del motor como información orientativa; no debe habilitar operaciones por sí sola.

`DatabaseAdapter` es la fachada actual para consumidores no visuales. `DatabaseAdapters.forSession(...)` devuelve un adaptador JDBC real que delega en `MetadataCatalog` y `EngineAdministration`; todavía no pretende cubrir DDL, respaldos o migraciones como si fueran capacidades universales.

`FULL` no aplica el umbral adaptativo de 200 tablas: recupera relaciones e índices para todo el conjunto leído, con comprobación de interrupción entre tablas. `ADAPTIVE` mantiene la ruta rápida para exploración y comparaciones interactivas grandes.

## Frontera de escritura prevista

Production Guardian debe usar la identidad y el ambiente de la conexión, el plan revisado y la evidencia del catálogo. La primera integración reutilizará `DatabaseTableMaintenance` y `TableMaintenance`. La entrada se podrá usar desde Swing o CLI, con el mismo rechazo de alcance obsoleto y registro de resultado. La política y la auditoría pertenecen al servicio, con independencia del cuadro de confirmación.

## Límites conocidos

- El catálogo JDBC actual enumera tablas, vistas y columnas; la enumeración profunda de objetos programables depende de cada adaptador.
- `SNAPSHOT` todavía es una política de captura en memoria; la persistencia histórica pertenece a la fase Time Machine.
- La separación completa en un SDK sin Swing, CLI y MCP todavía no está terminada.
- Ningún permiso se declara autorizado únicamente por teoría del motor; la matriz real requiere laboratorios aislados.
