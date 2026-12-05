# AdisDB — hoja maestra de ejecución

**Corte:** 0.19.132 publicada · 0.19.133 STABLE preparada localmente · 4 de diciembre de 2026
**Fuente funcional detallada:** [ADISDB_PLATFORM_ROADMAP.md](ADISDB_PLATFORM_ROADMAP.md)  
**Estado verificable:** [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md)

**Auditoría más reciente:** [docs/AUDIT-0.19.118-2026-12-03.md](docs/AUDIT-0.19.118-2026-12-03.md). El build también puede salir de OneDrive mediante `build.ps1 -BuildRoot <ruta>` o `ADISDB_BUILD_DIR`; Docker sigue bloqueado cuando el runtime no está instalado.

Este documento conserva el orden de trabajo del proyecto. No convierte una maqueta, un mock o una prueba aislada en capacidad terminada.

## Prioridades de Project Excellence

| Etapa | Estado del corte | Entregable verificable |
|---|---|---|
| 0. Correcciones críticas | En curso | Windows verificado. Repetir huella, compensación y restauración Oracle en Docker con la revisión corregida. Verificar el flujo manual con candidato aislado antes de cualquier promoción. |
| 1. Confiabilidad | Pendiente | Unificar la política de escritura y auditoría en Production Guardian. Después exigir autenticidad, caducidad y rotación para el manifiesto de actualización. |
| 2. Productividad | Parcial | Extender la inteligencia del editor a tipos, firmas, referencias correlacionadas y refactorización. |
| 3. Profundidad multimotor | Parcial | Ampliar adaptadores y administración con pruebas por versión, permisos y edición. |
| 4. Ingeniería de datos | Parcial | Añadir reanudación persistente, reconciliación y restauración con evidencia por ruta. |
| 5. Database DevOps | Parcial | Ampliar drift, aprobaciones, verificación de estructura/datos y promoción con roles de staging. |
| 6. Automatización | Parcial | Completar CLI y gobernanza MCP sobre servicios compartidos. |

[Scorecard y progreso](ADISDB_EXCELLENCE_SCORECARD.md) · [Comparativa vigente](docs/COMPARATIVA_IDES_0.19.132.md)

## Capacidades en desarrollo

### Fase 1 — Estabilización del núcleo

**Estado: PARTIAL.** El catálogo, las conexiones auxiliares, la cancelación, los límites de operaciones y la protección de resultados están implementados. La prueba PostgreSQL 16.9 cerró una conexión del laboratorio y confirmó que la recuperación conserva la base, el esquema y la otra sesión. La matriz de escritorio integra arranque del paquete, actualización y regresiones JDBC en Windows, Linux y macOS. GitHub Actions verificó Windows x64, Linux x64 y macOS ARM64 con la corrección de rutas. Queda ampliar la cobertura por arquitectura, motor y permisos.

### Fase 2 — Database DevOps y migraciones

**Estado: PARTIAL.** Existen comparación base/repositorio, tres vías, artefactos `up.sql`/`down.sql`/`verify.sql`, sandbox H2/SQLite, proveedores Docker Compose para MySQL/MariaDB/PostgreSQL/SQL Server/Oracle, progreso, aprobación criptográficamente ligada al artefacto, bloqueo en el servicio de migraciones, una revisión final con selección de ambiente, perfiles persistentes sin secretos, elección de una conexión destino independiente, auditoría local y políticas diferenciadas por ambiente. Faltan ejecutar laboratorios reales y verificar privilegios efectivos en cada servidor.

### Fase 3 — Laboratorios multimotor

**Estado: PARTIAL.** Los proveedores Docker para MySQL/MariaDB, PostgreSQL, SQL Server y Oracle usan una plantilla dentro del paquete, puertos locales asignados en cada ejecución y controladores preparados antes del arranque. SQLite y H2 usan destinos temporales locales. MariaDB 10.4.32 pasó una prueba nativa del servicio en una instancia temporal. En GitHub Actions pasaron MySQL, MariaDB, PostgreSQL y SQL Server con Docker. Oracle 23ai ejecutó la migración y compensación. Tras corregir el orden de lectura JDBC, apareció una segunda falla al incluir una tabla interna ajena al esquema. Se corrigió y se comprobó el alcance localmente. Falta revalidar la huella y restauración en Docker.

### Fase 4 — Núcleo multimotor y transferencias

**Estado: PARTIAL.** **Migrar tablas relacionadas** revisa tablas padre, dependientes y claves foráneas. Las tareas guardadas permiten mapear columnas, comparar por clave primaria y copiar filas faltantes hacia tablas existentes en una transacción. SQL Server 17 superó el respaldo y la restauración por JDBC. Las recetas de comparación, creación inicial y reanudación se integran con el programador. Quedan por verificar Oracle, ampliar los tipos y objetos propietarios y certificar la ejecución programada en la matriz nativa.

### Fase 5 — Automatización

**Estado: PARTIAL.** La CLI de migraciones prevalida, comprueba aprobaciones y ejecuta en laboratorios aislados. GitHub Actions añade un control automatizado. La promoción por CLI y GitHub Actions vincula ambiente, destino, aprobaciones y credenciales externas. El laboratorio local de staging con PostgreSQL y TLS comprobó la promoción y el rechazo de una verificación fallida. Quedan pendientes un ensayo de staging externo con los roles de ese ambiente, los controles del repositorio para producción y MCP Server.

### Fase 6 — Inteligencia y gobierno

**Estado: PARTIAL/PENDING.** Hay integración con proveedores de IA e inspecciones de alias, CTE, columnas de catálogo y comparaciones numéricas evidentes. El editor en desarrollo añade navegación a la posición exacta y validación de columnas calificadas en proyecciones explícitas de CTE y subconsultas. Siguen pendientes la detección de ambigüedad en columnas sin calificar, la resolución de firmas sobrecargadas y la cobertura completa de referencias correlacionadas. Falta completar Impact Analyzer, Time Machine, Performance Advisor, Health Center, SQL Testing Studio y Data Pipeline Studio.

## Orden siguiente obligatorio

1. Repetir Oracle con la corrección local y verificar permisos y versiones más allá de los casos ya aprobados.
2. Centralizar autorización, confirmación, alcance y auditoría de escrituras en Production Guardian, con prioridad en operaciones masivas.
3. Completar seguridad de distribución con firma verificable, caducidad, estado de confianza persistente y pruebas de actualización restringida. Ya se comprueban tamaño, SHA-256 y versión mínima instalada. [Evaluación del modelo de TUF](docs/signing.md#autenticidad-del-manifiesto).
4. Completar la paridad de transferencias y el despliegue controlado por ambiente.
5. Implementar CLI/MCP reutilizando servicios del núcleo sin depender de Swing.

## Reglas de continuidad

- No eliminar funcionalidades existentes ni modificar bases reales durante pruebas.
- No declarar una capacidad como terminada por compilar o por pasar un mock.
- Toda operación larga debe poder cancelarse, liberar recursos y conservar resultados anteriores sin presentarlos como actuales.
- Toda modificación de migración debe invalidar aprobaciones anteriores.
- No hacer `push` ni publicar remotamente sin autorización expresa.
