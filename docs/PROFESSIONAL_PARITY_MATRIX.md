# Matriz de paridad profesional

La comparación describe alcance funcional observable, no una medición de rendimiento. No se atribuyen capacidades a otros productos sin una prueba reproducible con el mismo servidor, dataset y hardware.

| Capacidad | AdisDB 0.19.96 | DBeaver | DataGrip | Navicat/dbForge | Estado de AdisDB |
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
| Protección de producción | Confirmaciones, modo lectura observado, auditoría local | Depende de configuración | Depende de configuración | Depende de configuración | PARTIAL; Guardian central pendiente |

## Conclusión

AdisDB ya tiene una base diferenciadora en la combinación de catálogo normalizado, revisión Database DevOps, asistente y distribución multiplataforma. La brecha principal frente a IDE maduros no es la cantidad de pantallas, sino la verificación real por motor, la profundidad de los adaptadores, el sandbox de migraciones, el análisis semántico SQL y la operación reproducible.
