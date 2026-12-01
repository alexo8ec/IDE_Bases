# Informe de estado de AdisDB 0.19.102

**Corte documentado:** 1 de diciembre de 2026<br>
**Entrega:** sandbox aislado de migraciones y evidencia verificable para Database DevOps<br>
**Estado:** compilación y paquete Windows generados localmente; publicación Git pendiente del usuario<br>
**Paquete:** `dist/AdisDB-0.19.102-win64.zip`<br>
**SHA-256:** `729983a6066a77a7200e9ce218eafcecdda3156df0a76bc980f2a27f71291e3d`<br>
**Tamaño:** 39.751.846 bytes

## Cambios verificables

- `MigrationSandboxService` recibe una fábrica de destino y rechaza cualquier conexión que no esté marcada como aislada; no abre ni descubre conexiones de producción.
- Los artefactos con `up.sql` y `verify.sql`, y con `down.sql` opcional, se ejecutan en fases separadas con progreso y cancelación cooperativa.
- `MigrationArtifactService` genera comprobaciones de tablas mediante el catálogo nativo de cada motor soportado; una verificación que no devuelve filas se marca como fallida.
- La evidencia registra el motor, producto, versión, controlador, URL JDBC, sentencias ejecutadas, huellas estructurales antes/después, advertencias, errores y clasificación de limpieza.
- Cuando existe `down.sql`, se intenta una compensación incluso si `verify.sql` falla. La interfaz no lo presenta como rollback transaccional universal.
- Se documentó el uso previsto en [MIGRATION_SANDBOX.md](MIGRATION_SANDBOX.md) y se añadieron límites explícitos para evitar confundir una prueba H2 con paridad de producción.
- Database DevOps conserva la lectura auxiliar de catálogo, cancelación y revisión de tres vías visible entregada en 0.19.100–0.19.101.

## Verificación ejecutada

- `build.ps1`: compilación correcta con JDK 17 después de incorporar el servicio y la prueba.
- `MigrationSandboxServiceTest`: prueba de integración con H2 en memoria real; cubre aplicación, verificación generada por catálogo, limpieza, huella recuperada, destino no aislado, cancelación y fallo de verificación con limpieza compensatoria.
- La batería completa de `test.ps1` terminó correctamente con loopback local habilitado para las pruebas HTTP de IA; todas las pruebas reportaron `OK`, incluida `MigrationSandboxServiceTest`, `DatabaseDevOpsPanelTest`, `ThreeWayReviewPanelTest`, `PartitionCatalogAdapterTest` y `PackagedVersionTest`.
- En modo headless persiste el aviso conocido de Swing `BasicTabbedPaneUI` después de `AppearanceTest`; la prueba continúa reportando `AppearanceTest: OK` y no cambia el resultado de la batería.
- La prueba no declara cobertura de MySQL/MariaDB, PostgreSQL, SQL Server u Oracle sin un laboratorio real con sus controladores y permisos.

## Cómo usar Database DevOps y el sandbox

1. Abre una conexión y entra en **Comparación → Database DevOps**.
2. Pulsa **Comparar ahora**; la lectura se ejecuta en segundo plano sobre una sesión auxiliar de solo lectura y la conexión principal queda libre.
3. Revisa **Cambios detectados**, marca los objetos y abre **Tres vías** para comparar base, repositorio/`HEAD` y espacio local.
4. Pulsa **Diseñar migración** y revisa `up.sql`, `verify.sql`, `down.sql` y `metadata.json`.
5. Ejecuta el artefacto en un destino temporal realmente aislado y conserva la evidencia. Solo después de revisarla se debe aplicar la migración en el destino real.

## Pendiente real

- Integrar la evidencia del sandbox en el diálogo visual de migraciones.
- Ejecutar laboratorios por motor, versión, edición y permisos; H2 en memoria no demuestra comportamiento de los servidores productivos.
- Añadir rollback por dependencias y validación de objetos existentes en el destino.
- Completar la matriz de catálogo de subparticiones, intervalos, jerarquías multinivel y permisos restringidos.
- Completar CLI/MCP, CI/CD con despliegues controlados y pruebas gráficas en sistemas compatibles.
- La publicación remota no se ejecuta desde esta sesión. El usuario debe añadir, confirmar y subir el paquete, el manifiesto, las fuentes y esta documentación.
