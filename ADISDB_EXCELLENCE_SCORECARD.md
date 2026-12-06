# AdisDB — evaluación de excelencia

**Corte local 0.19.134.** La evaluación incorpora la matriz remota de 0.19.133, la protección del Explorador y la primera línea base de catálogo y transferencia en PostgreSQL. El canal web anuncia 0.19.133 y el histórico continúa en 0.19.132. La comparación recoge capacidades documentadas de otros productos. [Estado y pruebas](IMPLEMENTATION_STATUS.md) · [Paridad profesional](docs/PROFESSIONAL_PARITY_MATRIX.md)

## Método

Cada dimensión se divide en cinco comprobaciones de hasta dos puntos. **2** significa que el escenario descrito pasó con evidencia reproducible. **1** indica una implementación parcial, o evidencia de integración con menor cobertura que el escenario. **0** significa que faltan implementación o evidencias suficientes. Cada criterio indica su puntuación y el alcance revisado. El total pondera la nota de cada dimensión por el peso solicitado.

La escala va de 0 (inexistente) a 10 (alcance completo y verificado). De 1 a 2 indica cobertura inicial, de 3 a 4 parcial, de 5 a 6 funcional con límites, de 7 a 8 avanzada en el alcance comprobado y 9 consolidada. Una avería crítica de integridad, seguridad o recuperación mantiene abierta la entrega, independientemente del promedio.

## Resultado por dimensión

| Dimensión | Peso | Nota / 10 | Comprobaciones y evidencia |
|---|---:|---:|---|
| Editor SQL y análisis semántico | 12 % | 6 | **2** Ejecución por lotes, editor y resultados cubiertos por la suite. **2** Alias, CTE y columnas proyectadas verificados en PostgreSQL 16.9. **1** Autocompletado e inspección con cobertura desigual entre dialectos. **0** Resolución general de tipos, sobrecargas y refactorización. **1** Navegación a incidencias con regresiones automatizadas y cobertura visual pendiente. |
| Conectividad y adaptadores nativos | 10 % | 7 | **2** Apertura JDBC en cuatro servidores de la matriz y en Oracle. **2** Túnel y validación del extremo en el laboratorio SSH. **2** Reconexión PostgreSQL comprobada con aislamiento entre sesiones. **1** Catálogo ampliado con permisos probados solo en parte. **0** Cobertura nativa de lectura y escritura documental. |
| Transferencias y migraciones de datos | 10 % | 6 | **2** Copia de tablas relacionadas y verificación de claves foráneas. **2** Comparación por clave y carga incremental idempotente. **1** Recetas programables con cobertura nativa parcial. **1** Índices, restricciones y rutinas ensayados en rutas concretas. **0** Reanudación desde puntos de control persistentes para lotes grandes con validación de equivalencia entre motores. |
| Database DevOps | 10 % | 7 | **2** Comparación base/Git/local ensayada con datos de prueba. **2** Artefactos versionados y aprobación invalidada tras editar. **2** Aplicación, verificación y compensación en cuatro motores Docker. **1** Promoción PostgreSQL probada con TLS local. **0** Verificación estructural nativa de Oracle tras el nuevo ajuste y validación completa de dependencias e índices. |
| Seguridad e integridad | 12 % | 7 | **2** Secretos y redacción comprobados en la suite. **2** Confirmación, alcance y dependencias de operaciones masivas probados en PostgreSQL, H2 y SQLite. **1** Integridad por HTTPS y SHA-256 con autenticidad firmada pendiente. **1** Políticas de ambiente y auditoría local con alcance parcial. **1** Production Guardian vincula aprobación, sesión y destino en el mantenimiento de tablas, los objetos almacenados, el editor, la cuadrícula y el administrador de usuarios. La promoción CLI protege su bloqueo ante la pérdida de la conexión física. Las rutas restantes de escritura conservan cobertura parcial. |
| Rendimiento y estabilidad | 10 % | 6 | **2** Límites por conexión, tiempos máximos y cancelación comprobados por el servicio. **2** Desglose por fases verificado por la suite. **1** Paginación y lectura en flujo con medición de escala pendiente. **1** Primera línea base p95 de catálogo y transferencia en PostgreSQL 16.9, con 20 muestras por escenario. **0** Estrés con fallos, sesiones concurrentes y tope de memoria medido. |
| Automatización, CLI y MCP | 8 % | 5 | **2** CLI de migración con prevalidación y laboratorio. **2** Tareas guardadas y ejecutor con exclusión, control de cambios y bloqueo persistente de reintentos tras una escritura interrumpida. **1** GitHub Actions con laboratorio de promoción local y staging externo pendiente. **0** Servidor MCP con permisos comprobados. **0** CLI integral de transferencia, respaldos y recuperación programada. |
| Administración DBA | 7 % | 4 | **2** Ciclo de usuarios y permisos verificado en H2. **1** Consultas y paneles de monitoreo con contratos de varios motores. **1** Catálogo, particiones y manejo de objetos con alcance parcial por motor. **0** Paridad de SQL Server Agent y Query Store. **0** Administración Oracle de PDB y Data Pump con verificación nativa. |
| Inteligencia artificial | 6 % | 3 | **2** Contrato HTTP local, selección de modelo y protección de redirecciones. **1** Contexto de catálogo acotado y revisión humana. **0** Evaluación reproducible de calidad por modelo y dialecto. **0** Cobertura de Guardian en propuestas y operaciones de IA. **0** Validación externa de Vicky y auditoría de información transmitida. |
| Experiencia de usuario y modelado | 5 % | 4 | **2** Pruebas de pestañas, cuadrículas y edición. **1** Paneles redimensionables y pruebas sin interfaz gráfica. **1** Diagramas ER y distribución con pruebas de componentes. **0** Flujos gráficos completos en tres sistemas y distintas escalas. **0** Modelado complejo con pruebas de comprensión y rendimiento. |
| Respaldos y recuperación | 5 % | 6 | **2** Restauraciones lógicas H2 y SQLite. **2** Restauraciones PostgreSQL y MariaDB con datos y restricciones. **2** SQL Server con Unicode, binarios, identidad, CHECK e índice filtrado. **0** Prueba de extremo a extremo Oracle pendiente. **0** Recuperación a un instante y ejercicios de restauración por versión, edición, fallo y permisos. |
| Distribución, pruebas y documentación | 5 % | 6 | **2** Cinco paquetes y hash/versión comprobados. **2** Arranque nativo en cinco combinaciones de sistema y CPU en CI 0.19.133 y pruebas dirigidas de actualizador. **1** Publicación manual con verificación previa comprobada localmente. **0** Firma y caducidad de los metadatos de actualización y validación pública de firma/notarización. **1** Estado y bitácora de evidencia disponibles con protocolos de aceptación pendientes. |

**Resultado ponderado · 5,82 / 10.** La línea base nativa eleva Rendimiento y estabilidad de 5 a 6. Para acreditar detección de regresiones queda por repetir la serie en builds sucesivos y con más cargas y motores. Seguridad mantiene 7. Queda cubrir otras rutas administrativas y ampliar las pruebas de permisos e interrupción a más motores. La autenticidad firmada de la distribución queda en la última etapa. Oracle y la reanudación persistente también siguen pendientes. [Mediciones y método](docs/PERFORMANCE_BENCHMARKS.md) · [Comparativa por IDE](docs/COMPARATIVA_IDES_0.19.134.md)

![Radar base de madurez de AdisDB 0.19.132](docs/images/excellence-0.19.132.svg)

## Cobertura observada y evolución

| Bloque | Ejecutado | Aprobado | Siguiente verificación |
|---|---:|---:|---|
| Escritorio en CI 0.19.133 | 5 combinaciones | 5 | Repetir la matriz con el candidato local |
| Docker en CI 0.19.133 | 5 trabajos | 3 | Oracle 23.5 requiere validar esquema y restauración. PostgreSQL requiere repetir tras HTTP 429. |
| Laboratorios embebidos | 2 motores | 2 | Ampliar escenarios y alcance de compensación |
| Comparación de rendimiento | 0 | — | Medir catálogos, paginación, transferencias y restauración con el mismo conjunto de pruebas |

- **Publicación 0.19.132** · 6 de 8 comprobaciones remotas aprobadas. Windows falló al comparar rutas equivalentes y Oracle falló durante la lectura de metadatos. [Primera matriz](https://github.com/alexo8ec/IDE_Bases/actions/runs/47343232509)
- **Revisión f785713** · 7 de 8 comprobaciones aprobadas. Windows quedó verificado. La falla de Oracle pasó a la enumeración del esquema. [Segunda matriz](https://github.com/alexo8ec/IDE_Bases/actions/runs/47424698752)

- **Revisión 6b202d8.** Pasaron los cinco escritorios y tres laboratorios. PostgreSQL y Oracle quedaron abiertos. [Matriz 0.19.133](https://github.com/alexo8ec/IDE_Bases/actions/runs/47457489505)

El gráfico conserva la primera medición con esta rúbrica (5,60/10). Los puntajes de cortes anteriores se calcularon con otros criterios. Las próximas sesiones podrán agregar puntos históricos al repetir la misma evaluación ponderada.
