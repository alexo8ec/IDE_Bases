# AdisDB 0.19.125 frente a cinco IDE de bases de datos

Corte del 4 de diciembre de 2026. Se comparan los flujos principales que cubre cada edición con la implementación y las pruebas disponibles en AdisDB. Las notas son una evaluación técnica de cobertura y madurez. El rendimiento, la fiabilidad en producción y la experiencia de uso en equipos equivalentes requieren pruebas comparativas independientes.

## Estado de la entrega

| Flujo | Implementado | Evidencia y alcance |
|---|---|---|
| Editor SQL | Autocompletado basado en catálogo, alias, CTE, columnas de subconsultas derivadas y alcance del cursor | Pruebas de consultas y del editor. El análisis de proyecciones explícitas ya está cubierto. Quedan proyecciones `*` en ámbitos virtuales, referencias correlacionadas completas, rutinas con sobrecargas e inspecciones de tipos |
| Transferencia de índices | Copia índices secundarios ordinarios, simples, compuestos y únicos con columnas ordenadas. Los nombres se generan en el destino para evitar conflictos con tablas existentes | Verificación de unicidad en H2 y SQLite y del orden de columnas en H2. Los índices parciales, funcionales y con opciones propietarias requieren adaptación y pruebas por motor |
| Transferencia de rutinas | Genera borradores de procedimientos y funciones para MySQL/MariaDB y para SQL Server dentro de su dialecto. Traduce el subconjunto de funciones aritméticas INTEGER de MySQL/MariaDB hacia PostgreSQL y SQL Server | Contratos de generación y rechazo de expresiones incompatibles. Pendiente validar DDL y resultados nativamente contra ambos destinos. La traducción general de procedimientos, efectos sobre datos y permisos sigue abierta |
| CLI y CI/CD | CLI sin interfaz gráfica con salida JSON, validación del artefacto, aprobación opcional y sandbox. GitHub Actions verifica artefactos y ejecuta una prueba sintética aislada | Casos locales de aceptación y rechazo con H2. Pendiente ejecutar en GitHub y completar promoción por entorno, credenciales externas, desfases de esquema y registro de despliegues |
| Distribución y calidad | Compilación local de Java. Se mantienen los paquetes del canal de referencia de la versión anterior | Pendientes pruebas nativas de Windows, Linux y macOS del mismo corte, laboratorios Docker y firma del manifiesto |

## Calificación de AdisDB respecto a cada producto

La referencia 10 representa cobertura madura de los flujos prioritarios de ese producto. La nota pondera editor **25 %**, transferencia y sincronización **25 %**, automatización **20 %**, conectores y administración **10 %**, DevOps **10 %** y evidencia de calidad **10 %**. En cada dimensión 5 significa un flujo funcional de alcance parcial, 7 incluye los casos habituales y 9 exige cobertura amplia con evidencia suficiente. Para SQLyog y dbForge se compara principalmente MySQL/MariaDB. En los demás se evalúa el uso multimotor.

| Referencia | Editor | Transferencia | Automatización | Motores | DevOps | Evidencia | AdisDB / 10 |
|---|---:|---:|---:|---:|---:|---:|---:|
| SQLyog Ultimate | 8 | 7 | 6 | 8 | 8 | 6 | **7,2** |
| DataGrip | 5 | 6 | 7 | 6 | 8 | 6 | **6,2** |
| Navicat Premium Enterprise | 7 | 5 | 5 | 6 | 7 | 6 | **5,9** |
| DBeaver Enterprise | 6 | 5 | 5 | 5 | 7 | 6 | **5,6** |
| dbForge Studio for MySQL Enterprise | 7 | 6 | 5 | 8 | 7 | 6 | **6,4** |

## Brechas concretas

- **SQLyog Ultimate.** Priorizar sincronización programada de MySQL/MariaDB con reintentos y diferencias por fila, además de respaldos repetibles y equivalencia de rutinas, eventos y triggers. [SQLyog Knowledge Base](https://sqlyogkb.webyog.com/) · [Sincronización mediante SJA](https://webyog.com/article/157-starting-database-synchronization/)
- **Navicat Premium Enterprise.** Completar mapeos entre tipos y motores, transferencia de objetos relacionados, perfiles reutilizables, sincronización de datos y automatización de importaciones, exportaciones y restauraciones. [Matriz de Navicat Premium](https://www3.navicat.com/en/products/navicat-premium-feature-matrix) · [Manual de Navicat](https://www.navicat.com/manual/pdf_manual/en/navicat_17/win_manual/navicat_en.pdf)
- **DataGrip.** Completar resolución de símbolos por dialecto, inspecciones, firmas, referencias, navegación, refactorización y comparación detallada de DDL y rutinas. El punto comparado de automatización es el conjunto de flujos de escritorio y de línea de comandos documentados por JetBrains. [Autocompletado](https://www.jetbrains.com/help/datagrip/auto-completing-code.html) · [Comparación y migración](https://www.jetbrains.com/help/datagrip/schema-comparison-and-migration.html) · [Línea de comandos](https://www.jetbrains.com/help/datagrip/working-with-the-ide-features-from-command-line.html)
- **DBeaver Enterprise.** Ampliar cobertura de catálogos y controladores, mapeo de datos, comparación, tareas reutilizables y programables. [Autocompletado](https://dbeaver.com/docs/dbeaver/SQL-Assist-and-Auto-Complete/) · [Transferencia de datos](https://dbeaver.com/docs/dbeaver/Data-migration/) · [Gestión de tareas](https://dbeaver.com/docs/dbeaver/Task-Management/)
- **dbForge Studio for MySQL Enterprise.** Ampliar comparación de datos y esquemas, informes y ejecución de comparaciones, transferencias y respaldos desde la CLI. [SQL Editor](https://docs.devart.com/studio-for-mysql/user-interface-concepts/working-with-text-editor.html) · [Comparación por CLI](https://docs.devart.com/studio-for-mysql/comparing-and-synchronizing-database-schemas/comparing-schemas-through-cmd.html) · [Automatización](https://www.devart.com/dbforge/mysql/studio/)

## Orden de las siguientes entregas

1. Verificar los cinco motores en Docker, la transferencia de índices opcionales y las rutinas traducidas contra PostgreSQL y SQL Server. Medir tiempo de carga del catálogo y sugerencias para bases grandes.
2. Completar transferencia de índices parciales y funcionales, restricciones, triggers y rutinas. Registrar equivalencias por par de motores, reanudación después de fallos y validación de filas y estructura.
3. Ampliar el editor con gramática por dialecto, firmas sobrecargadas, resolución de nombres, diagnósticos y refactorización. Medir precisión y latencia en un corpus fijo.
4. Completar la promoción de migraciones desde CI/CD con destino explícito, credenciales externas, aprobación y verificación posterior. Ejercitar rollback y recuperación, firmar el canal de actualización y probar los instaladores nativos.

## CLI de validación

```text
java -jar build/nexodb-studio.jar --cli version
java -jar build/nexodb-studio.jar --cli migration validate H2 migrations/001
java -jar build/nexodb-studio.jar --cli migration sandbox H2 migrations/001
java -jar build/nexodb-studio.jar --cli migration validate H2 migrations/001 --require-approval
java -jar build/nexodb-studio.jar --cli migration plan H2 migrations
```

La prevalidación extrae sentencias, verifica archivos obligatorios y metadatos y calcula la huella. El plan comprueba versiones, orden, dependencias y reversibilidad. La validación por ejecución corresponde al sandbox del motor indicado. El código de salida es 0 para éxito, 1 para validación fallida y 2 para argumentos inválidos. El flujo de GitHub ejecuta el artefacto sintético y prevalida los artefactos encontrados en `migrations/`.
