# Matriz de paridad profesional

AdisDB 0.19.153 permite ensayar desde la CLI la restauración de respaldos portátiles H2 y SQLite y conserva los disparadores de SQLite. Frente a los flujos de respaldo de Navicat y dbForge, quedan la repetición programada de los ensayos, la restauración automatizada con aprobación de destino, las pruebas en distintas versiones de servidor y la recuperación a un instante. [Matriz de pruebas](TEST_MATRIX.md#019153--disparadores-sqlite-y-ensayos-de-restauración)

AdisDB 0.19.151 conserva la distribución al abrir diagramas ER extensos y permite localizar una tabla desde la lista y exportar la zona visible. Quedan las pruebas de edición, comprensión y rendimiento con diagramas complejos en más sistemas. [Matriz de pruebas](TEST_MATRIX.md#019151--diagramas-er-extensos)

AdisDB 0.19.150 mantiene el menú principal y las acciones del editor visibles en ventanas compactas y deja espacio para los resultados al aumentar el escalado. El recorrido se verificó en Windows. Quedan la comprobación gráfica en Linux y macOS y las pruebas de modelado complejo. [Matriz de pruebas](TEST_MATRIX.md#019150--consultas-en-ventanas-compactas)

El diseño de AdisDB 0.19.149 incorpora superficies diferenciadas, controles adaptables y la opción de cambiar la apariencia del editor SQL de forma independiente. La separación entre apariencia del editor y de la aplicación toma como referencia el flujo de personalización de Visual Studio 2026. [Referencia de diseño](https://devblogs.microsoft.com/visualstudio/a-first-look-at-the-all%E2%80%91new-ux-in-visual-studio-2026/)

En 0.19.148, la creación de respaldos y la verificación SHA-256 ya se pueden automatizar desde la CLI. Se usa el mismo formato de respaldo que el programador. Frente a SQLyog, Navicat y dbForge quedan la restauración automatizada con aprobación del destino, la recuperación a un instante y la sincronización con reglas de conflicto. [Matriz de pruebas](TEST_MATRIX.md#019148--respaldo-y-verificación-por-cli)

## Comparación por flujo · AdisDB 0.19.147

La puntuación ponderada de AdisDB mide el alcance verificado en su propio repositorio. Las capacidades de los otros productos se consultaron en su documentación oficial. La comparación de rendimiento entre productos sigue pendiente.

| Producto | Qué ofrece en el mismo flujo | Qué le falta a AdisDB |
|---|---|---|
| DataGrip | Análisis de archivos y fuentes de datos, navegación por referencias y comparación de esquemas. | AdisDB localiza tablas y vistas y permite previsualizar el renombrado de referencias calificadas. Quedan la resolución de tipos y sobrecargas por dialecto, la navegación a más clases de símbolos y cambios seguros en varios archivos. [Análisis de proyecto](https://www.jetbrains.com/help/datagrip/project-analysis.html) · [Comparación de esquemas](https://www.jetbrains.com/help/datagrip/schema-comparison-and-migration.html) |
| DBeaver Enterprise / Ultimate | Compara pares de tablas y resultados de consulta, genera SQL de sincronización y permite automatizar tareas. | AdisDB compara pares con mapeos y recetas reutilizables. Falta generar un plan de sincronización selectiva desde ese mismo comparador y validarlo contra un resultado parcial, deriva y permisos. [Comparación de datos](https://dbeaver.com/docs/dbeaver/Data-compare/) · [Gestión de tareas](https://dbeaver.com/docs/dbeaver/Task-Management/) |
| Navicat Premium | Transferencia entre motores con opciones de mapeo, perfiles y automatización. | AdisDB copia familias de tablas, conserva claves compuestas y reanuda por lotes. Falta completar mapeos persistentes para diferencias de tipos, valores predeterminados, restricciones, rutinas y restauración programada. [Transferencia](https://www.navicat.com/en/products/data-transfer?product=navicat-premium) |
| SQLyog Ultimate | Sincronización MySQL/MariaDB y respaldos con el agente SJA. | AdisDB programa recetas y registra la recuperación. Falta completar la sincronización programada de cambios, reglas de conflicto, reintentos y restauración verificada de las tareas. [Agente SJA](https://faq.webyog.com/content/27/114/en/introduction-to-the-_sqlyog-job-agent_-sja.html) · [Sincronización](https://sqlyogkb.webyog.com/article/161-synchronize-database) |
| dbForge Studio for MySQL | Comparación de datos mediante CLI, informes y scripts de sincronización. | AdisDB incluye informes y CLI de comparación y promoción. Falta unificar comparación, sincronización y auditoría reproducible por columna y fila. [Comparación por CLI](https://docs.devart.com/studio-for-mysql/comparing-and-synchronizing-data-in-databases/comparing-data-through-cmd.html) |
| MySQL Workbench | Asistente para migrar a MySQL con revisión del esquema convertido y copia de datos. | AdisDB permite destinos de varios motores y revisa las dependencias. Quedan la revisión objeto por objeto de conversiones, el manejo guiado de incompatibilidades y más pruebas con varias versiones de MySQL. [Migration Wizard](https://dev.mysql.com/doc/workbench/en/wb-migration.html) |

La [comparativa 0.19.134](COMPARATIVA_IDES_0.19.134.md) revisa cinco flujos para cada uno de siete IDE y cita la documentación oficial. El mapa histórico de 17 referencias, incluidas las herramientas especializadas por motor, sigue disponible en la [comparativa 0.19.132](COMPARATIVA_IDES_0.19.132.md). La [evaluación ponderada](../ADISDB_EXCELLENCE_SCORECARD.md) registra por separado la madurez interna de AdisDB.

## Comparación de datos en el candidato 0.19.134

| Flujo de referencia | Avance comprobado | Brecha abierta |
|---|---|---|
| Informe de datos de dbForge | Informe HTML con resumen por tabla, límite de lectura y cobertura parcial. | Informes por columna y ejecución por CLI. [Documentación de dbForge](https://docs.devart.com/studio-for-mysql/comparing-and-synchronizing-data-in-databases/datacompare-arguments.html) |
| Comparación de DBeaver Enterprise | Mapeo de columnas y clave. El SQL de sincronización queda limitado a tablas comparadas completamente. | Comparación de tablas arbitrarias, resultados SQL y tareas de comparación reutilizables fuera de las recetas de migración. [Documentación de DBeaver](https://dbeaver.com/docs/dbeaver/Data-compare/) |

## Cambios de paridad hasta el candidato 0.19.144

| Área | Alcance actual de AdisDB | Siguiente brecha comprobable |
|---|---|---|
| Protección de escrituras | El mantenimiento, la cuadrícula y el editor revisan el destino. La copia de tablas vuelve a comprobar la definición y exige el nombre calificado antes de reemplazar. PostgreSQL 16.9 conservó el destino al fallar el intercambio por bloqueo o por una vista dependiente. Las tareas con escritura se pausan si el ejecutor se interrumpe y conservan el avance registrado. | Ampliar las pruebas de reemplazo a otros servidores, permisos limitados y pérdida de sesión. TablePlus documenta la revisión del SQL pendiente de la cuadrícula antes de confirmar o descartar. [TablePlus Safe Mode](https://tableplus.com/docs/gui-tools/code-review-and-safemode) |
| Editor SQL | Inspecciones por ámbito con alias, columnas ambiguas y referencias correlacionadas verificadas en PostgreSQL y MariaDB. | El proyecto ya localiza tablas y vistas y permite previsualizar el renombrado de referencias calificadas. Quedan más clases de símbolos, resolución de coerciones y refactorizaciones de ámbito y dialecto. DataGrip documenta estas familias de funciones sobre su análisis de proyecto. [DataGrip Project Analysis](https://www.jetbrains.com/help/datagrip/project-analysis.html) |
| Transferencias | Migración de tablas relacionadas con comparación por clave y reanudación programada de PostgreSQL a MySQL y MariaDB. SQLite y SQL Server LocalDB recuperaron una copia interrumpida con clave foránea compuesta. Las búsquedas agrupadas en PostgreSQL bajaron de 14 004 a 284 en un ensayo de 7 002 filas. | El comparador de pares explícitos de tablas y resultados SELECT se usa desde receta, programador y CLI. Quedan la sincronización desde estas comparaciones, mayores volúmenes y la verificación de Oracle en Docker. [DBeaver Enterprise y Ultimate Data Compare](https://dbeaver.com/docs/dbeaver/Data-compare/) |
| Recuperación y distribución | Cinco combinaciones de escritorio y cinco laboratorios nativos aprobados en CI sobre 0.19.138. Oracle y SQL Server restauraron un respaldo lógico. GitHub publicó los archivos verificados de escritorio. | Probar instalación con una cuenta restringida, ampliar los casos de restauración y cerrar la autenticidad del canal en la etapa de firmas. [Estado de implementación](../IMPLEMENTATION_STATUS.md) |

La comparación recoge capacidades descritas en la documentación de cada producto y evidencia reproducible de AdisDB. Una comparación de rendimiento requiere el mismo servidor, datos y hardware.

**Corte histórico:** AdisDB 0.19.118 · 3 de diciembre de 2026. La referencia a AdisDB 0.19.99 queda conservada como historial y no debe usarse para decidir si una capacidad ya está implementada.

### Avance local de 0.19.124 y criterios abiertos

| Área | Evidencia propia | Criterio pendiente |
|---|---|---|
| Database DevOps | Artefactos revisables, aprobaciones ligadas a los archivos, perfiles de destino, sandbox H2/SQLite probado | Ejecutar las pruebas de los cinco proveedores Docker y cubrir permisos de lectura, DML y DDL por versión |
| Distribución | Cinco paquetes de prueba con arquitectura, tamaño, SHA-256 y selección del actualizador verificados | Autenticidad del manifiesto con autoridad independiente y pruebas nativas de instalación y actualización |
| Productividad SQL | Explorador por motor, edición de resultados y menús de tablas y bases | Autocompletado semántico por dialecto y catálogos grandes con tiempos medidos |
| Transferencia y recuperación | Copia de tablas con staging, importación y comparación de estructura | Paridad de índices, triggers, rutinas y permisos, reanudación verificable y restauración ensayada |
| Automatización e inteligencia | Tareas de aplicación y extensión inicial de diagnósticos | CLI estable, MCP con permisos, CI/CD por ambientes y análisis de impacto reproducible |

El [estado de implementación](../IMPLEMENTATION_STATUS.md) registra las pruebas de esta entrega. La tabla histórica siguiente conserva el corte 0.19.118.

| Capacidad | AdisDB 0.19.118 | DBeaver | DataGrip | Navicat/dbForge | Estado de AdisDB |
|---|---|---|---|---|---|
| Conectores relacionales | MySQL/MariaDB, SQL Server, PostgreSQL, Oracle, SQLite, H2 | Amplios | Amplios | Amplios | PARTIAL; adaptadores por motor en consolidación |
| MongoDB/Redis | Explorador nativo con lectura MQL inicial | Extensiones/conectores | Conectores según edición | Soporte según producto | PARTIAL; Mongo CRUD, Explain y edición documental pendientes |
| Editor SQL | Editor, resultados, edición y autocompletado existente | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | PARTIAL; falta AST semántico por dialecto |
| Comparación de esquemas | Base/repositorio y tres vías inicial | Disponible según producto | Disponible | Disponible | PARTIAL; falta resolución completa y drift |
| Migraciones | `up.sql`, `down.sql`, `verify.sql`, metadatos | Disponible mediante herramientas | Disponible | Disponible | PARTIAL; falta sandbox real y aprobaciones |
| Diagramas ER | Layout, progreso y navegación grande | Disponible | Disponible | Disponible | PARTIAL; falta virtualización y benchmarks extremos |
| Administración de servidores | Paneles específicos iniciales | Amplia según conector | Integraciones | Amplia según edición | PARTIAL |
| IA de bases de datos | Vicky y proveedores configurables | Varía por edición | Asistente integrado | Varía por producto | EVOLUCIÓN; debe incluir evidencias y permisos |
| CLI/MCP | Contratos en diseño | No comparable directamente | No comparable directamente | No comparable directamente | MISSING como producto estable |
| CI/CD | Plantillas y validaciones iniciales | Integraciones externas | Integraciones externas | Integraciones externas | PARTIAL; falta despliegue controlado |
| Protección de producción | Confirmaciones ligadas al destino en el Explorador, el editor y la cuadrícula. Auditoría local y bloqueo de sesión en la promoción CLI | Depende de configuración | Depende de configuración | Depende de configuración | PARTIAL. Objetos almacenados con pruebas específicas. Quedan rutas de administración y tareas |

## Conclusión

AdisDB ya tiene una base diferenciadora en la combinación de catálogo normalizado, revisión Database DevOps, asistente y distribución multiplataforma. La brecha principal frente a IDE maduros no es la cantidad de pantallas, sino la verificación real por motor, la profundidad de los adaptadores, el sandbox de migraciones, el análisis semántico SQL y la operación reproducible.

## Auditoría reproducida en 0.19.118

| Flujo | Implementación actual | Evidencia de esta sesión | Resultado | Limitación profesional |
|---|---|---|---|---|
| Conectar, catálogo y consulta | Catálogo normalizado, lectura asíncrona, cancelación y resultados protegidos | `build.ps1`; pruebas de catálogo y cancelación de la suite | PASSED | Faltan matrices por versión, edición y privilegios reales |
| Database DevOps | Base/repositorio/tres vías, artefactos revisables, aprobación y destino explícito | `DatabaseDevOpsPanelTest`, `ThreeWaySchemaDiffTest`, `ThreeWayReviewPanelTest` | PASSED | Docker y servidores reales bloqueados en este entorno |
| Sandbox | H2 y SQLite locales; Compose generado automáticamente para cinco motores | `MigrationSandboxServiceTest`, `SandboxProvidersTest` | PARCIAL/BLOCKED | El IDE no puede sustituir el daemon Docker del sistema |
| Transferencia | Traducción de tipos/defaults, staging y reanudación por clave | `TableCopyStagingTest`, `TransferCompatibilityPolicyTest` | PASSED | Índices, triggers, rutinas, permisos y checkpoints multimotor pendientes |
| Distribución | Versión 0.19.118, ZIP y manifiesto con SHA-256 verificados | `tools/verify-release-artifacts.ps1` | PASSED | Firma pública y downgrade protection pendientes |
| IA / automatización | Cliente IA con contrato local; CLI/MCP aún no producto estable | `AiClientTest` (loopback permitido) | PARCIAL/BLOCKED | Requiere consentimiento, token privado, Tailscale y revisión humana |

Las etiquetas `DBeaver`, `DataGrip` y `Navicat/dbForge` de la tabla superior son referencias funcionales acotadas, no afirmaciones de rendimiento ni de paridad completa; no se ejecutó una comparación externa en esta sesión.

## Tres siguientes entregas

1. **P0 — Laboratorio real multimotor.** Criterio: PostgreSQL, MySQL/MariaDB, SQL Server y Oracle ejecutan `up.sql`, rechazan un `verify.sql` fallido, invalidan una aprobación modificada y limpian contenedor/volumen con roles de lectura, DML y DDL documentados.
2. **Distribución.** Verificar rechazo de downgrade e instalación con cuenta restringida. Dejar firma del manifiesto y cadena de confianza de escritorio y Android para la última etapa.
3. **P1 — Automatización gobernada.** Criterio: CLI/MCP expone introspección y prevalidación usando los mismos servicios, exige destino/aprobación/permisos y deja auditoría sin secretos antes de ejecutar cualquier SQL.
