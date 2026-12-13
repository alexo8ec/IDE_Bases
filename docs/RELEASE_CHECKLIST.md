# Lista de entrega

## Preparación y verificación

1. Revisa la versión, el changelog y el [estado de implementación](../IMPLEMENTATION_STATUS.md). Mantén las compilaciones de prueba fuera de `dist`. Para preparar una entrega estable local, usa los nombres fijos de los archivos rastreados y comprueba todos los manifiestos antes de integrar el cambio.
2. Compila con Java 17 y ejecuta `test.ps1`. Registra la evidencia de interfaces, cancelación, recuperación, seguridad y permisos aplicables.
3. Un cambio de `VERSION` en `main` inicia automáticamente la entrega STABLE de escritorio. Si esa revisión ya contiene los paquetes de la versión, Actions verifica y reutiliza esos mismos archivos. Si el manifiesto corresponde a la versión anterior, Actions compila los nuevos paquetes. **Actions → Publicar AdisDB → Run workflow** permite repetir una entrega y elegir canal.
4. El candidato permanece como artefacto de la ejecución hasta terminar las pruebas. La matriz cubre Windows x64, Linux x64/ARM64, macOS Intel/ARM64 y Docker con MySQL, MariaDB, PostgreSQL, SQL Server y Oracle. La verificación de escritorio ejecuta el lanzador del paquete y prueba las ventanas con el JAR distribuido mediante `python tools/verify-desktop.py --bundled-desktop`. En Linux la matriz inicia una pantalla virtual con Xvfb. El trabajo registra la revisión, la versión y las huellas del paquete, del manifiesto y del JAR.
5. El trabajo de publicación recibe ese candidato, valida los cinco recibos contra sus archivos y exige que la revisión de `main` siga siendo la probada. El archivo `native-evidence.json` guarda la evidencia validada junto con los manifiestos del canal. El canal STABLE actualiza también la entrega histórica de GitHub Releases.
6. Verifica ambas direcciones de manifiesto y el SHA-256 de sus archivos después de la publicación autorizada. Registra el enlace, la revisión y las pruebas.

El trabajo que escribe en GitHub y sincroniza el enlace histórico exige una matriz aprobada. El canal de actualización directo lee `dist` de `main`: un push que incluya esos archivos los deja accesibles desde ese momento. Para que el canal directo cambie solo después de las pruebas, integra el código y `VERSION` y deja que Actions publique los paquetes. El hash sirve para verificar integridad. El estado de firma y autenticidad se registra aparte. [Firma de distribución](signing.md)

## Bloqueos del corte 0.19.132

- [x] Windows recuperó la versión anterior en la prueba de relanzamiento y pasó el reemplazo de la instalación temporal.
- [x] Se verificó el orden del nuevo flujo, los permisos y el rechazo local de candidatos inválidos.
- [ ] Repetir Oracle 23.5 con la huella por esquema y completar respaldo/restauración.
- [ ] Ejecutar los trabajos recién añadidos para Linux ARM64 y macOS Intel.
- [ ] Completar firma de manifiestos, notarización y pruebas de instalación con permisos restringidos.
- [ ] Integrar la revisión de entrega y verificar los manifiestos remotos.
