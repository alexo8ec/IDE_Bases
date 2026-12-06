# AdisDB — hoja maestra de ejecución

**Corte del 4 de diciembre de 2026.** Canal web 0.19.133, enlace histórico 0.19.132 y correcciones de confiabilidad en el candidato local.
**Fuente funcional detallada:** [ADISDB_PLATFORM_ROADMAP.md](ADISDB_PLATFORM_ROADMAP.md)  
**Estado verificable:** [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md)

**Auditoría más reciente:** [docs/AUDIT-0.19.118-2026-12-03.md](docs/AUDIT-0.19.118-2026-12-03.md). El build también puede salir de OneDrive mediante `build.ps1 -BuildRoot <ruta>` o `ADISDB_BUILD_DIR`; Docker sigue bloqueado cuando el runtime no está instalado.

Este documento conserva el orden de trabajo del proyecto. No convierte una maqueta, un mock o una prueba aislada en capacidad terminada.

## Prioridades de Project Excellence

| Etapa | Estado del corte | Entregable verificable |
|---|---|---|
| 0. Correcciones críticas | En curso | Cinco combinaciones de escritorio aprobadas en CI. Repetir Oracle con resolución nativa del esquema y PostgreSQL Docker con descarga JDBC resiliente. |
| 1. Confiabilidad | Parcial | El Explorador, el editor y la cuadrícula vinculan la aprobación al destino. La promoción CLI conserva el bloqueo en la misma conexión física. Completar administración y tareas. La firma y la cadena de confianza de distribución quedan para la última etapa. |
| 2. Productividad | Parcial | Extender la inteligencia del editor a tipos, firmas, referencias correlacionadas y refactorización. |
| 3. Profundidad multimotor | Parcial | Ampliar adaptadores y administración con pruebas por versión, permisos y edición. |
| 4. Ingeniería de datos | Parcial | Añadir reanudación persistente, reconciliación y restauración con evidencia por ruta. |
| 5. Database DevOps | Parcial | Ampliar drift, aprobaciones, verificación de estructura/datos y promoción con roles de staging. |
| 6. Automatización | Parcial | Completar CLI y gobernanza MCP sobre servicios compartidos. |

[Scorecard y progreso](ADISDB_EXCELLENCE_SCORECARD.md) · [Matriz de paridad actualizada](docs/PROFESSIONAL_PARITY_MATRIX.md)

## Capacidades en desarrollo

### Fase 1 — Estabilización del núcleo

**Estado: PARTIAL.** El catálogo, las conexiones auxiliares, la cancelación, los límites de operaciones y la protección de resultados están implementados. La prueba PostgreSQL 16.9 cerró una conexión del laboratorio y confirmó que la recuperación conserva la base, el esquema y la otra sesión. La matriz de escritorio integra arranque del paquete, actualización y regresiones JDBC en Windows, Linux y macOS. GitHub Actions verificó Windows x64, Linux x64 y ARM64, y macOS x64 y ARM64 en 0.19.133. La instalación interactiva con permisos restringidos queda pendiente. [Matriz remota](https://github.com/alexo8ec/IDE_Bases/actions/runs/47457489505)

### Fase 2 — Database DevOps y migraciones

**Estado: PARTIAL.** Existen comparación base/repositorio, tres vías, artefactos `up.sql`/`down.sql`/`verify.sql`, sandbox H2/SQLite, proveedores Docker Compose para MySQL/MariaDB/PostgreSQL/SQL Server/Oracle, progreso, aprobación criptográficamente ligada al artefacto, bloqueo en el servicio de migraciones, una revisión final con selección de ambiente, perfiles persistentes sin secretos, elección de una conexión destino independiente, auditoría local y políticas diferenciadas por ambiente. Los ensayos acumulados cubren MySQL, MariaDB, PostgreSQL y SQL Server. Quedan Oracle en el candidato actual y los escenarios de privilegios efectivos por motor.

### Fase 3 — Laboratorios multimotor

**Estado: PARTIAL.** Los proveedores Docker para MySQL/MariaDB, PostgreSQL, SQL Server y Oracle usan una plantilla dentro del paquete, puertos locales asignados en cada ejecución y controladores preparados antes del arranque. SQLite y H2 usan destinos temporales locales. MariaDB 10.4.32 pasó una prueba nativa del servicio en una instancia temporal. En GitHub Actions pasaron MySQL, MariaDB, PostgreSQL y SQL Server con Docker. Oracle 23ai ejecutó la migración y compensación. Tras corregir el orden de lectura JDBC, apareció una segunda falla al incluir una tabla interna ajena al esquema. El siguiente ensayo remoto se detuvo al devolver JDBC un esquema vacío. El candidato consulta `SYS_CONTEXT` para resolver el esquema activo y aplica el mismo criterio al respaldo portátil. Falta acreditar huellas y restauración con ese ajuste en Docker. [Prueba de Oracle](https://github.com/alexo8ec/IDE_Bases/actions/runs/47457489505/job/145476162272)

### Fase 4 — Núcleo multimotor y transferencias

**Estado: PARTIAL.** **Migrar tablas relacionadas** revisa tablas padre, dependientes y claves foráneas. Las tareas guardadas permiten mapear columnas, comparar por clave primaria y copiar filas faltantes hacia tablas existentes en una transacción. SQL Server 17 superó el respaldo y la restauración por JDBC. Las recetas de comparación, creación inicial y reanudación se integran con el programador. Quedan por verificar Oracle, ampliar los tipos y objetos propietarios y certificar la ejecución programada en la matriz nativa.

### Fase 5 — Automatización

**Estado: PARTIAL.** La CLI de migraciones prevalida, comprueba aprobaciones y ejecuta en laboratorios aislados. GitHub Actions añade un control automatizado. La promoción por CLI y GitHub Actions vincula ambiente, destino, aprobaciones y credenciales externas. El laboratorio local de staging con PostgreSQL y TLS comprobó la promoción, el rechazo de una verificación fallida, la exclusión entre conexiones y la interrupción al perder la sesión titular del bloqueo. Quedan pendientes un ensayo de staging externo con los roles de ese ambiente, los controles del repositorio para producción y MCP Server.

### Fase 6 — Inteligencia y gobierno

**Estado: PARTIAL/PENDING.** Hay integración con proveedores de IA e inspecciones de alias, CTE, columnas de catálogo y comparaciones numéricas evidentes. El editor en desarrollo añade navegación a la posición exacta y validación de columnas calificadas en proyecciones explícitas de CTE y subconsultas. El editor detecta columnas sin calificar ambiguas, reconoce referencias correlacionadas y propone alias del ámbito visible. Falta ampliar el análisis de expresiones y tipos, resolver funciones sobrecargadas y probar los casos nativos restantes. [Estado del editor](IMPLEMENTATION_STATUS.md#editor-sql--siguiente-entrega-en-desarrollo) Falta completar Impact Analyzer, Time Machine, Performance Advisor, Health Center, SQL Testing Studio y Data Pipeline Studio.

## Orden siguiente obligatorio

1. Repetir Oracle y PostgreSQL Docker con las correcciones locales. El criterio de Oracle incluye huellas antes y después y restauración con los datos y restricciones del ensayo.
2. Extender Production Guardian desde el mantenimiento, los objetos almacenados, el editor, la cuadrícula, la promoción CLI y el administrador de usuarios hacia las demás rutas de administración y tareas. Los scripts programados comprueban la base o el esquema de ejecución. Los scripts y las migraciones que escriben requieren revisión si el ejecutor se interrumpe antes de registrar el resultado. Comprobar privilegios efectivos y pérdidas de sesión en los motores restantes.
3. Extender la comparación con informe HTML y protección de lecturas parciales a pares arbitrarios, resultados SQL y tareas. Añadir reanudación persistente y validar el despliegue por ambiente. [Comparativa por IDE](docs/COMPARATIVA_IDES_0.19.134.md)
4. Implementar CLI/MCP reutilizando servicios del núcleo sin depender de Swing. Avanzar también en análisis semántico, recuperación y regresiones de rendimiento.
5. Cerrar al final la firma verificable, la caducidad y la cadena de confianza de distribución cuando esté disponible la autoridad de firma. Las pruebas de instalación y actualización que se puedan ejecutar sin esa autoridad continúan en paralelo. [Evaluación del modelo de TUF](docs/signing.md#autenticidad-del-manifiesto).

## Reglas de continuidad

- No eliminar funcionalidades existentes ni modificar bases reales durante pruebas.
- No declarar una capacidad como terminada por compilar o por pasar un mock.
- Toda operación larga debe poder cancelarse, liberar recursos y conservar resultados anteriores sin presentarlos como actuales.
- Toda modificación de migración debe invalidar aprobaciones anteriores.
- No hacer `push` ni publicar remotamente sin autorización expresa.
