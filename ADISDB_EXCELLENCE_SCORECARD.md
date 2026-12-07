# AdisDB — evaluación de excelencia

**Corte local 0.19.152.** AdisDB conservó en H2 claves foráneas, restricciones únicas y datos al restaurar un respaldo. También verificó el rechazo de un reemplazo con una dependencia externa. [Estado y pruebas](IMPLEMENTATION_STATUS.md) · [Paridad profesional](docs/PROFESSIONAL_PARITY_MATRIX.md)

## Método

Cada dimensión se divide en cinco comprobaciones de hasta dos puntos. **2** significa que el escenario descrito pasó con evidencia reproducible. **1** indica una implementación parcial, o evidencia de integración con menor cobertura que el escenario. **0** significa que faltan implementación o evidencias suficientes. Cada criterio indica su puntuación y el alcance revisado. El total pondera la nota de cada dimensión por el peso solicitado.

La escala va de 0 (inexistente) a 10 (alcance completo y verificado). De 1 a 2 indica cobertura inicial, de 3 a 4 parcial, de 5 a 6 funcional con límites, de 7 a 8 avanzada en el alcance comprobado y 9 consolidada. Una avería crítica de integridad, seguridad o recuperación mantiene abierta la entrega, independientemente del promedio.

## Resultado por dimensión

| Dimensión | Peso | Nota / 10 | Comprobaciones y evidencia |
|---|---:|---:|---|
| Editor SQL y análisis semántico | 12 % | 6 | **2** Ejecución por lotes, editor y resultados cubiertos por la suite. **2** Alias, CTE y columnas proyectadas verificados en PostgreSQL 16.9. **1** Autocompletado e inspección con cobertura desigual entre dialectos. **0** Resolución general de tipos, sobrecargas y refactorización. **1** Navegación a incidencias con regresiones automatizadas y cobertura visual pendiente. |
| Conectividad y adaptadores nativos | 10 % | 7 | **2** Apertura JDBC en cuatro servidores de la matriz y en Oracle. **2** Túnel y validación del extremo en el laboratorio SSH. **2** Reconexión PostgreSQL comprobada con aislamiento entre sesiones. **1** Catálogo ampliado con permisos probados solo en parte. **0** Cobertura nativa de lectura y escritura documental. |
| Transferencias y migraciones de datos | 10 % | 7 | **2** Copia de tablas relacionadas y verificación de claves foráneas. **2** Comparación por clave y carga incremental idempotente. **1** Recetas programables con cobertura nativa parcial. **1** Índices, restricciones y rutinas ensayados en rutas concretas. **1** Reanudación persistente verificada con PostgreSQL y MySQL sobre 50 002 filas, escrituras concurrentes y revisión antes del reintento. SQLite y SQL Server LocalDB verificaron claves compuestas. PostgreSQL 16.9 verificó las búsquedas agrupadas con latencia añadida. Oracle Free pasó 602 filas en CI 0.19.145. MySQL 8.4.13 y LocalDB recuperaron 602 filas tras el cierre del ejecutor en 0.19.147. Quedan cargas mayores con concurrencia y más combinaciones nativas. [Pruebas de transferencia](docs/TEST_MATRIX.md) |
| Database DevOps | 10 % | 8 | **2** Comparación base/Git/local ensayada con datos de prueba. **2** Artefactos versionados y aprobación invalidada tras editar. **2** Aplicación, verificación y compensación en cinco motores Docker. **1** Promoción PostgreSQL probada con TLS local. **1** Huella estructural nativa de Oracle comprobada. Queda completar la validación de dependencias e índices. |
| Seguridad e integridad | 12 % | 7 | **2** Secretos y redacción comprobados en la suite. **2** Confirmación, alcance y dependencias de operaciones masivas probados en PostgreSQL, H2 y SQLite. **1** Integridad por HTTPS y SHA-256 en el canal público. El canal administrado comprueba Ed25519, caducidad y retrocesos con claves de prueba. **1** Políticas de ambiente y auditoría local con alcance parcial. **1** Production Guardian vincula aprobación, sesión y destino en el mantenimiento de tablas, los objetos almacenados, el editor, la cuadrícula y el administrador de usuarios. La promoción CLI protege su bloqueo ante la pérdida de la conexión física. Las rutas restantes de escritura conservan cobertura parcial. |
| Rendimiento y estabilidad | 10 % | 6 | **2** Límites por conexión, tiempos máximos y cancelación comprobados por el servicio. **2** Desglose por fases verificado por la suite. **1** Paginación y lectura en flujo con medición de escala pendiente. **1** Primera línea base p95 de catálogo y transferencia en PostgreSQL 16.9, con 20 muestras por escenario. **0** Estrés con fallos, sesiones concurrentes y tope de memoria medido. |
| Automatización, CLI y MCP | 8 % | 6 | **2** CLI de migración con prevalidación y laboratorio. **2** Tareas guardadas y ejecutor con exclusión, control de cambios y bloqueo persistente de reintentos tras una escritura interrumpida. **1** GitHub Actions con laboratorio de promoción local y staging externo pendiente. **0** Servidor MCP con permisos comprobados. **1** Creación y verificación de respaldos desde la CLI, con restauración comprobada desde el importador. Quedan la transferencia y la restauración protegida desde la CLI. |
| Administración DBA | 7 % | 4 | **2** Ciclo de usuarios y permisos verificado en H2. **1** Consultas y paneles de monitoreo con contratos de varios motores. **1** Catálogo, particiones y manejo de objetos con alcance parcial por motor. **0** Paridad de SQL Server Agent y Query Store. **0** Administración Oracle de PDB y Data Pump con verificación nativa. |
| Inteligencia artificial | 6 % | 3 | **2** Contrato HTTP local, selección de modelo y protección de redirecciones. **1** Contexto de catálogo acotado y revisión humana. **0** Evaluación reproducible de calidad por modelo y dialecto. **0** Cobertura de Guardian en propuestas y operaciones de IA. **0** Validación externa de Vicky y auditoría de información transmitida. |
| Experiencia de usuario y modelado | 5 % | 6 | **2** Pruebas de pestañas, cuadrículas y edición. **1** Paneles redimensionables y pruebas sin interfaz gráfica. **1** Diagramas ER y distribución con pruebas de componentes. **1** Recorrido gráfico de consulta en Windows, entre 1024 y 1500 píxeles y hasta 150 % de escalado. Quedan Linux y macOS y otros recorridos. **1** Reapertura, navegación y exportación verificadas con un diagrama de 1.002 tablas y 501 claves foráneas en H2. Quedan pruebas de comprensión, edición de modelos complejos y rendimiento en más equipos. |
| Respaldos y recuperación | 5 % | 8 | **2** Restauraciones lógicas H2 y SQLite. H2 2.4.240 conserva claves compuestas y únicas y bloquea el reemplazo con dependencias externas. **2** Restauraciones PostgreSQL y MariaDB con datos y restricciones. **2** SQL Server con Unicode, binarios, identidad, CHECK e índice filtrado. **2** Oracle Free 23.5 restauró Unicode, RAW(16), valor predeterminado y clave primaria en un segundo contenedor. **0** Recuperación a un instante y ejercicios de restauración por versión, edición, fallo y permisos. |
| Distribución, pruebas y documentación | 5 % | 6 | **2** Empaquetado para cinco combinaciones de sistema y CPU con verificación de versión y SHA-256. **2** Arranque nativo en cinco combinaciones de sistema y CPU en CI 0.19.138 y pruebas dirigidas de actualizador. **1** Publicación estable completada en CI; queda probar instalación interactiva con una cuenta restringida. **0** Firma y caducidad de los metadatos de actualización y validación pública de firma/notarización. **1** Estado y bitácora de evidencia disponibles con protocolos de aceptación pendientes. |

**Resultado ponderado · 6,30 / 10.** La corrección de H2 refuerza el respaldo lógico ya puntuado. Quedan la recuperación a un instante, la verificación gráfica en Linux y macOS y la edición de diagramas complejos. [Matriz de pruebas](docs/TEST_MATRIX.md) · [Mediciones y método](docs/PERFORMANCE_BENCHMARKS.md)

![Radar base de madurez de AdisDB 0.19.132](docs/images/excellence-0.19.132.svg)

## Cobertura observada y evolución

| Bloque | Ejecutado | Aprobado | Siguiente verificación |
|---|---:|---:|---|
| Escritorio en CI 0.19.138 | 5 combinaciones | 5 | Instalación interactiva con una cuenta restringida |
| Docker en CI 0.19.138 | 5 trabajos | 5 | Ampliar roles y escenarios de interrupción |
| Laboratorios embebidos | 2 motores | 2 | Ampliar escenarios y alcance de compensación |
| Comparación de rendimiento | 0 | — | Medir catálogos, paginación, transferencias y restauración con el mismo conjunto de pruebas |

- **Publicación 0.19.132** · 6 de 8 comprobaciones remotas aprobadas. Windows falló al comparar rutas equivalentes y Oracle falló durante la lectura de metadatos. [Primera matriz](https://github.com/alexo8ec/IDE_Bases/actions/runs/47343232509)
- **Revisión f785713** · 7 de 8 comprobaciones aprobadas. Windows quedó verificado. La falla de Oracle pasó a la enumeración del esquema. [Segunda matriz](https://github.com/alexo8ec/IDE_Bases/actions/runs/47424698752)

- **Revisión 6b202d8.** Pasaron los cinco escritorios y tres laboratorios. PostgreSQL y Oracle quedaron abiertos. [Matriz 0.19.133](https://github.com/alexo8ec/IDE_Bases/actions/runs/47457489505)

El gráfico conserva la primera medición con esta rúbrica (5,60/10). Los puntajes de cortes anteriores se calcularon con otros criterios. Las próximas sesiones podrán agregar puntos históricos al repetir la misma evaluación ponderada.
