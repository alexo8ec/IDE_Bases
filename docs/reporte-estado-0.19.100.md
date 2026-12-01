# Informe de estado de AdisDB 0.19.100

**Corte documentado:** 1 de diciembre de 2026  
**Entrega:** P0.9 — lectura aislada de Database DevOps y revisión de tres vías visible  
**Estado:** compilación y paquete Windows generados localmente; publicación Git pendiente del usuario  
**Paquete:** `dist/AdisDB-0.19.100-win64.zip`

**SHA-256 del paquete:** `1e7391f55758e16fc4350bb9ecbff5a7313d509896873562b280cda59d3801c9` (coincide con `dist/update-manifest.json`).

## Cambios verificables

- Database DevOps obtiene una conexión auxiliar de solo lectura para leer el catálogo. La sesión principal queda disponible para abrir otra conexión o continuar una consulta mientras la comparación trabaja en segundo plano.
- La cancelación intenta interrumpir la sesión auxiliar que ejecuta la lectura, además de cancelar el trabajador de la interfaz. Los resultados anteriores se conservan hasta que una nueva comparación termina correctamente.
- La revisión de tres vías conserva una altura mínima para la tabla de diferencias y para las fuentes Base conectada, Repositorio / HEAD y Espacio local. Las filas tienen una altura legible y no se reducen a una franja indistinguible cuando hay pocos cambios.
- El paquete mantiene la versión incorporada `0.19.100`, el canal `STABLE` y la URL HTTPS del manifiesto que debe publicarse junto con el ZIP.

## Verificación ejecutada

- `build.ps1`: compilación correcta con JDK 17.
- `package.ps1 -Channel STABLE`: paquete portable Windows generado correctamente.
- SHA-256 calculado localmente y comparado con `dist/update-manifest.json`.
- `ThreeWayReviewPanelTest` y `DatabaseDevOpsPanelTest` incluidos en la batería de pruebas para verificar la visibilidad de la revisión y del selector.

## Cómo usar Database DevOps

1. Abre una conexión y selecciona **Comparación → Database DevOps**.
2. Elige el proyecto SQL y la base conectada. **Comparar ahora** inicia la lectura en segundo plano; mientras tanto puedes cancelar sin cerrar la aplicación.
3. Revisa la tabla **Cambios detectados**. Marca únicamente los objetos que quieras incluir en una migración y selecciona una fila para revisar su SQL y su rollback.
4. En **Tres vías**, compara Base conectada, Repositorio / HEAD y Espacio local. Si hay conflicto, selecciona la fuente que debe conservarse antes de diseñar la migración.
5. Pulsa **Diseñar migración** para generar `up.sql`, `down.sql`, `verify.sql` y `metadata.json`. AdisDB no aplica esos cambios automáticamente: deben revisarse y ejecutarse de forma controlada.

## Limitaciones y pendientes

- La conexión auxiliar permite concurrencia limitada por sesión; si las dos ranuras de lectura están ocupadas, la operación espera hasta diez segundos y muestra el motivo en el estado.
- Las pruebas nativas siguen siendo de contrato; faltan laboratorios reales por versión, edición y permisos para cada motor.
- La comparación no despliega automáticamente ni sustituye la revisión humana; los conflictos no deben convertirse en migraciones sin resolver.
- La publicación remota no se ejecutó desde esta sesión. El usuario debe añadir, confirmar y subir los cambios, incluyendo el ZIP y `dist/update-manifest.json`, para que la aplicación pueda ofrecer `0.19.100`.
