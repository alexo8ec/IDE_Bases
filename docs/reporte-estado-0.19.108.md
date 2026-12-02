# Informe de estado de AdisDB 0.19.108

**Corte:** 2 de diciembre de 2026  
**Estado:** corrección de bloqueo de Database DevOps compilada; publicación Git pendiente del usuario  
**Entrega:** lectura de catálogo controlada como operación en segundo plano.

## Corrección aplicada

- La comparación de Database DevOps ahora se registra en el coordinador de operaciones en segundo plano.
- Respeta el tiempo máximo configurado en Preferencias/Operaciones en segundo plano.
- El botón Cancelar detiene la lectura y conserva la última comparación válida.
- Si el controlador JDBC no responde dentro del límite, la pantalla informa “Tiempo agotado” y queda disponible para reintentar.
- Las actualizaciones de Swing se ejecutan en el hilo correcto, incluso cuando el tiempo máximo cancela automáticamente la operación.
- Si no hay una conexión auxiliar disponible, DevOps no reutiliza la conexión principal: informa el motivo y permite reintentar.
- Al cancelar, la sesión auxiliar se cierra para liberar una llamada de metadatos que el controlador pudiera haber dejado esperando.
- La espera por un cupo de operación también está limitada; una comparación en cola termina de forma informativa en lugar de quedarse indefinida.

## Verificación

- `build.ps1`: OK con JDK 17.
- `DatabaseDevOpsPanelTest`: OK (selector visible después de comparación asíncrona).
- La batería completa llegó a fallar únicamente en pruebas dependientes del entorno: servidor local de IA/portapapeles bloqueado por el entorno de ejecución; no se observó fallo de compilación.

## Artefacto entregable

- Paquete: `dist/AdisDB-0.19.108-win64.zip`
- Tamaño: 39.791.003 bytes
- SHA-256: `171230ca899642a46bf39fc6e04bff4b8875c5ff23fab097a96478bad90adf47`
- Manifiesto: `dist/update-manifest.json` actualizado a 0.19.108.

## Pendientes

- Repetir la batería completa en una sesión Windows interactiva con portapapeles disponible.
- Ejecutar laboratorios reales por motor y validar cancelación contra controladores JDBC que respondan lentamente.
- Añadir telemetría local opcional de duración por fase del catálogo para identificar qué controlador provoca esperas.

No se hizo `commit` ni `push` automáticamente.
