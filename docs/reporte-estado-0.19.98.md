# Informe de estado de AdisDB 0.19.98

**Corte documentado:** 1 de diciembre de 2026  
**Entrega:** P0.7 — campana de notificaciones con contador superpuesto  
**Estado:** compilación local verificable; publicación remota pendiente de que el usuario haga `add`, `commit`, `push` y `pull`  
**Paquete:** `dist/AdisDB-0.19.98-win64.zip`

## Cambios verificables

- La campana de notificaciones se mantiene como un botón compacto en la barra de estado.
- Sin novedades pendientes solo se muestra el icono de campana, sin un `0` ni texto adicional.
- Con una actualización pendiente, el número se pinta como una insignia circular superpuesta en la esquina superior derecha de la campana.
- Los contadores mayores de 99 se resumen como `99+` y la insignia conserva contraste en los temas claro y oscuro.
- El panel inferior derecho de notificaciones conserva la corrección de 0.19.97: notas largas desplazables y acciones de detalle/instalación accesibles.

## Verificación ejecutada

- `build.ps1`: correcto con JDK 17.
- `AppearanceTest`: correcto.
- `LanguageSwitchTest`: correcto.
- `DatabaseDevOpsPanelTest`: correcto.
- `PackagedVersionTest`: correcto para el JAR generado con 0.19.98.
- La verificación visual de la insignia debe repetirse en Windows con tema claro, oscuro y escalas HiDPI.
- `package.ps1 -Channel STABLE`: paquete Windows y `dist/update-manifest.json` generados localmente.

## Limitaciones y siguientes pasos

- No se hizo `git add`, `commit`, `push` ni publicación remota; el paquete queda preparado para que el usuario lo incorpore al repositorio.
- La insignia es visual y representa la cantidad de notificaciones que actualmente mantiene AdisDB; la persistencia de múltiples noticias editoriales sigue pendiente.

SHA-256 del paquete: `aafdadc300fe37d6da35eed6af739db4b6b27647f63545f7124f2b0a198344af`; debe coincidir con `dist/update-manifest.json` después de ejecutar el empaquetado.

El manifiesto toma automáticamente los primeros cambios del encabezado correspondiente en `CHANGELOG.md`, limpiando Markdown para que la ventana **Novedades de esta versión** describa esta corrección.
