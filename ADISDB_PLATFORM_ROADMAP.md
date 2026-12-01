# AdisDB — Hoja de ruta por fases

Este documento separa el estado comprobable del producto de las maquetas y propuestas de diseño. Una fase solo se marca como completada cuando existe código, prueba automatizada y documentación de sus limitaciones.

## Fase 1 — Consolidación del núcleo y catálogo

**Estado: iniciada.**

- `SchemaMetadataReader` continúa siendo el lector compatible con las pantallas actuales.
- `MetadataCatalog` añade una representación reutilizable para futuras capas de DevOps, CLI y MCP.
- El catálogo conserva la identidad del motor, producto y controlador, modo de solo lectura, capacidades conocidas, advertencias, objetos normalizados y una huella estructural SHA-256.
- En catálogos de hasta 200 tablas también normaliza claves primarias, claves foráneas e índices.
- En catálogos mayores usa lectura adaptativa y evita consultas por tabla; informa explícitamente que las relaciones detalladas fueron omitidas.
- La lectura no modifica la conexión ni almacena filas de datos.
- La huella es determinista para comparar snapshots y detectar cambios estructurales.

### Criterios verificados

- Lectura de tablas, vistas y columnas mediante JDBC.
- Capacidades específicas según el motor, sin presentar funciones no nativas de SQLite.
- Inmutabilidad del snapshot entregado a las capas superiores.
- Huella estable para el mismo catálogo.

### Pendiente de esta fase

- La comparación de esquemas ya consume pares de catálogos normalizados en modo rápido, manteniendo lecturas paralelas y compatibilidad con la interfaz actual.
- `DatabaseDevOpsPanel` ya consume el catálogo normalizado en modo adaptativo: usa claves e índices en catálogos pequeños y evita consultas por tabla cuando el catálogo supera el umbral.
- `DatabaseDevOpsPanel` muestra advertencias de lectura parcial sin bloquear la interfaz y deja las diferencias estructurales listas para revisión.
- Las relaciones detalladas ya se utilizan para detectar diferencias de claves e índices en el panel Database DevOps cuando están disponibles.
- `MetadataCatalog.readCached` reutiliza snapshots inmutables por sesión durante 15 segundos; el botón de comparación invalida explícitamente el catálogo antes de releer.
- Registrar versión, edición y permisos reales por conexión.
- Incorporar cancelación y caché con expiración para catálogos grandes.
- Añadir dependencias derivadas de vistas, procedimientos y funciones.

## Fase 2 — Comparación base ↔ repositorio

**Estado: iniciada.**

- `SchemaRepositoryReader` convierte archivos de `schema/` en objetos normalizados y calcula huellas estructurales.
- `DatabaseDevOpsPanel` compara tablas por columnas normalizadas y distingue `Sin cambios`, `Modificado`, `Solo base` y `Solo repositorio`.
- El lector del repositorio también reconoce claves primarias, claves foráneas e índices declarados en `CREATE TABLE`.
- Las tablas pequeñas comparan columnas, valores predeterminados, claves e índices con el catálogo de la base; las bases grandes informan cuando el modo rápido omite relaciones.
- La acción de diseñar migración genera `up.sql`, `down.sql`, `verify.sql` y `metadata.json`; las operaciones destructivas quedan como rollback revisable.
- Las definiciones de procedimientos, vistas y otros objetos permanecen como revisión de DDL hasta que exista introspección comparable por motor.
- Las diferencias de alto riesgo no generan `DROP` automático.

### Pendiente de esta fase

- Ampliar la normalización de valores predeterminados y tipos para expresiones específicas de cada dialecto.
- Reconocer esquemas y nombres calificados sin colisiones.
- Generar migraciones `up`, `down` y `verify` con scripts seguros por motor.
- Añadir pruebas con proyectos reales y diferencias entre dialectos.

### Verificación actual

- `MetadataCatalogTest`: identidad, capacidades, huella e inmutabilidad.
- `SchemaMetadataReaderTest`: catálogo grande con lectura adaptativa y selección de objetos.
- `SchemaRepositoryReaderTest`: columnas, claves e índices declarados en el repositorio.
- `ComparisonWindowTest`: selección real de objetos y comparación sin incluir casillas no seleccionadas.
- Compilación completa con `build.ps1` sin errores.
- La suite completa avanzó hasta las pruebas de pestañas; `QueryTabsTest` aún falla de forma aislada al restaurar la selección de una fila (`-1` en vez de `0`). No pertenece a los archivos modificados en estas fases y queda registrado como pendiente de estabilidad de UI.

## Fase 3 — Comparación de tres vías

**Estado: iniciada.**

- `ThreeWaySchemaDiff` compara la base conectada, el estado comprometido en `HEAD` y el árbol de trabajo local.
- Distingue estados sincronizados, cambios locales, cambios del repositorio, objetos exclusivos y conflictos.
- Los conflictos se muestran como revisión de alto riesgo y quedan excluidos del diseño automático de migraciones.
- La lectura de `HEAD` es de solo lectura y no hace checkout, merge ni ejecución SQL.
- Database DevOps incorpora la señal de tres vías cuando el proyecto tiene Git inicializado.
- Las eliminaciones se atribuyen al repositorio o al espacio local solo cuando el otro lado aún coincide con la base; si ambos lados divergen, el estado queda como conflicto de revisión.

### Pendiente de esta fase

- Resolver conflictos mediante una vista de tres paneles con selección explícita de origen.
- Comparar cambios locales de procedimientos, vistas y funciones con introspección específica por motor.
- Añadir una prueba de integración por rama y merge; la clasificación de archivo eliminado ya cuenta con cobertura unitaria para eliminación local, eliminación del repositorio y conflicto.

## Fase 3.1 — Diagramas ER sin superposición

**Estado: iniciada.**

- `DiagramLayout` distribuye las tarjetas en filas con alturas reales y separación fija, evitando que tablas grandes monten las siguientes.
- El generador completo reorganiza las tarjetas al terminar la carga por lotes, incluso con cientos de tablas.
- El borde de las tarjetas se redujo a un tratamiento más sutil, conservando los colores por tabla y la legibilidad de las relaciones.
- Se verificó la distribución con 901 tarjetas sin intersecciones.

## Fase 3.2 — Entrega y licenciamiento visibles

**Estado: iniciada.**

- Las actualizaciones automáticas se anuncian en un centro de notificaciones no modal con contador en la barra inferior y acciones para revisar, descartar o instalar.
- La licencia activa se presenta como información de cliente, identificador, inicio, vencimiento y tiempo restante; cargar una licencia nueva queda como acción explícita y admite archivo o código.
- El actualizador mantiene la verificación SHA-256 y el flujo de instalación existente.
- La apariencia general adopta una paleta inspirada en Visual Studio 2026 para modo claro y oscuro, sin cambiar la distribución de paneles, pestañas ni divisores.
- Los botones de confirmación conservan contraste legible cuando reciben el foco del teclado, tanto en modo claro como oscuro.
- Los botones deshabilitados mantienen una apariencia diferenciada pero legible; ya no dependen del hover para que se vea su texto, incluidos diálogos de actualización y confirmación.
- El centro de notificaciones se presenta como un panel lateral flotante y el detalle de una actualización como una ventana central con novedades, integridad y acciones de instalación.

### Pendiente

- Persistir notificaciones editoriales y preferencias de lectura.
- Añadir firma verificable del manifiesto además del hash del paquete.
- Probar la actualización completa en Windows, macOS y Linux con permisos restringidos.
- Persistir preferencias visuales más detalladas y contrastarlas con una revisión visual en los tres sistemas.

## Fase 4 — Migraciones, rollback y sandbox

**Estado: iniciada.**

- La comparación visual genera el paquete completo de revisión dentro de `V<versión>__<descripción>/`: `up.sql`, `down.sql`, `verify.sql` y `metadata.json` con huellas SHA-256, motor y origen.
- El descubridor acepta tanto ese formato de carpeta como las migraciones planas existentes (`V...__descripcion.sql` y sus auxiliares), sin convertir `down`, `verify` ni `metadata` en migraciones ejecutables.
- La ejecución mantiene validación de dependencias, checksum, transacciones cuando el motor las admite y cancelación.

### Pendiente

- Ejecutar `verify.sql` en un sandbox temporal autorizado por motor antes de aplicar.
- Añadir rollback por dependencias y validación de objetos existentes en destino.
- Probar el paquete generado en versiones y permisos reales de cada motor.

## Fase 5 — CLI y MCP Server

Pendiente. Reutilizará los servicios del núcleo con JSON estructurado, cancelación, timeouts, permisos, auditoría y aislamiento de secretos.

## Fases posteriores

Database Intelligence, Impact Analyzer, Time Machine, Performance Advisor, Health Center, gobierno de datos, SQL Testing Studio, CI/CD y nuevos conectores se implementarán después de estabilizar las fases anteriores.

## Regla de verificación

Las imágenes de referencia orientan el diseño visual. No se utilizan para declarar una capacidad como implementada. La matriz por motor y las pruebas reales por versión, edición y permisos son la autoridad funcional.
