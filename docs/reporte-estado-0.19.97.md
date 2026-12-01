# Informe de estado de AdisDB 0.19.97

**Corte documentado:** 1 de diciembre de 2026  
**Entrega:** P0.6 — centro de notificaciones redimensionable y acciones de actualización accesibles  
**Estado:** compilación local verificable; publicación remota pendiente de que el usuario haga `add`, `commit`, `push` y `pull`  
**Paquete:** `dist/AdisDB-0.19.97-win64.zip`

## Cambios verificables

- El centro de notificaciones se ancla a la esquina inferior derecha sin invadir la barra de tareas ni quedar recortado por la barra de estado.
- El panel tiene una altura amplia estilo centro de notificaciones y respeta el área útil del monitor activo.
- Las notas de una actualización se muestran en un área desplazable; su longitud ya no empuja **Ver detalles** ni **Actualizar ahora** fuera de la ventana.
- El panel exterior también tiene desplazamiento vertical para futuras notificaciones, conservando el comportamiento no modal.
- El cambio mantiene los colores y controles del tema claro/oscuro y no mueve la barra de acciones ni el espacio de trabajo.

## Verificación ejecutada

- `build.ps1`: correcto con JDK 17.
- `AppearanceTest`: correcto.
- `LanguageSwitchTest`: correcto.
- `DatabaseDevOpsPanelTest`: correcto.
- `PackagedVersionTest`: correcto para el JAR generado con 0.19.97.
- La prueba gráfica de centrado de diálogos se mantiene como `skipped` en entorno sin display; debe repetirse en Windows con la aplicación visible para validar el anclaje en varios monitores y escalas DPI.
- `package.ps1 -Channel STABLE`: paquete Windows y `dist/update-manifest.json` generados localmente.

## Limitaciones y siguientes pasos

- La verificación visual final debe realizarse en Windows con tema claro y oscuro, barra de tareas en distintas posiciones y escalas HiDPI.
- El botón **Actualizar ahora** conserva la descarga/instalación existente; esta entrega corrige su accesibilidad dentro del panel, no cambia el flujo de instalación.
- No se hizo `git add`, `commit`, `push` ni publicación remota; el paquete queda preparado para que el usuario lo incorpore al repositorio.

SHA-256 del paquete: `PENDIENTE_DE_GENERAR`; debe coincidir con `dist/update-manifest.json` después de ejecutar el empaquetado.

El manifiesto toma automáticamente los primeros cambios del encabezado correspondiente en `CHANGELOG.md`, limpiando Markdown para que la ventana **Novedades de esta versión** describa esta corrección.
