# Instrucciones del repositorio AdisDB

- Trabaja por entregas pequeñas. Consulta primero [el estado de implementación](IMPLEMENTATION_STATUS.md), [el orden de trabajo](ADISDB_MASTER_ROADMAP.md) y [la evaluación](ADISDB_EXCELLENCE_SCORECARD.md).
- Conserva Java 17, JDBC, Swing y FlatLaf. Antes de añadir otro servicio de catálogo, migración, transferencia o seguridad, revisa los que ya usan la interfaz, la CLI y las tareas.
- Compila con `./build.ps1` o `bash ./build.sh`. En Windows ejecuta `./test.ps1`. Prepara los controladores de prueba con `python tools/verify-desktop.py --drivers-only`. Documenta las pruebas omitidas y su motivo.
- Comprueba los paquetes con `tools/verify-release-artifacts.ps1` y el arranque nativo con `tools/verify-desktop.py --dist-root <carpeta>`. Para pruebas usa una salida separada de `dist`. Cuando se solicite una entrega publicable desde el actualizador, deja los paquetes y manifiestos en los archivos rastreados de `dist` y conserva los nombres fijos. Mantén Android versionado de forma independiente.
- Usa solo bases, perfiles y datos desechables para las pruebas de escritura. Conserva aprobaciones ligadas al destino y a la versión del artefacto. Registra fallos de compensación y exposiciones de datos como bloqueos.
- Separa capacidad implementada de cobertura y evidencia observada. Registra versión, edición, plataforma, permisos y datos de prueba cuando cambien la interpretación del resultado.
- Una entrega de escritorio usa los mismos nombres rastreados en `dist`. Al integrar un cambio de `VERSION` en `main`, el flujo verifica el candidato con la matriz nativa y promueve los artefactos verificados. Los cambios directos de `dist` en `main` llegan al canal estable. Un push iniciado desde una sesión de trabajo requiere autorización.
