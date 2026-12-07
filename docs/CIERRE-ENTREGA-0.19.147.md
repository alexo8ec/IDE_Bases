# AdisDB 0.19.147 · cierre de la entrega relacional

**Dictamen · CANDIDATO LOCAL VERIFICADO.** Pasaron las pruebas locales y la
verificación de paquetes. La promoción queda pendiente de la matriz nativa de
esta revisión, la instalación restringida, el staging externo y la cadena de
confianza pública.

**Corte del 6 de diciembre de 2026.** Candidato local con base
`36230932dd214c992ce0856fdedae15707290388` (0.19.146) y cambios locales. Las
pruebas de escritura se ejecutaron solo en laboratorios desechables.

## Versión disponible y automatización

El manifiesto público de `main/dist` devolvió 0.19.146. GitHub Releases seguía
mostrando 0.19.140. El flujo de 0.19.146 aprobó las cinco combinaciones de
escritorio y los laboratorios de PostgreSQL, MariaDB, SQL Server y Oracle.
MySQL falló antes de iniciar el proceso que simula la interrupción porque el
laboratorio intentaba descargar Connector/J aunque ya venía en el paquete.
GitHub omitió la etapa de publicación al fallar ese trabajo. Los archivos
fijos de `main/dist` se sirven directamente y pueden cambiar antes de que ese
flujo apruebe la promoción. [Canal de actualización](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/update-manifest.json) ·
[GitHub Releases](https://github.com/alexo8ec/IDE_Bases/releases/tag/adisdb-stable) ·
[CI 0.19.146](https://github.com/alexo8ec/IDE_Bases/actions/runs/47725573766)

La 0.19.145 ya corrigió el escenario Oracle que falló con `ORA-08177` en
0.19.142. Oracle Free recuperó 602 filas con una clave foránea compuesta.
SQL Server de servidor 16.00.4145 recuperó 352 filas después de interrumpir
el ejecutor tras confirmar 250, y comprobó 301 relaciones. [CI 0.19.145](https://github.com/alexo8ec/IDE_Bases/actions/runs/47721670852)

## Cambios y evidencia de 0.19.147

| Flujo | Comprobación |
|---|---|
| Copia múltiple | La revisión captura los extremos JDBC, el contexto de base y las definiciones. Antes de escribir, se revalida el alcance y se fijan las dos sesiones físicas. H2, MySQL y MariaDB probaron cambios en las definiciones, copia de dependencias, reintentos y conservación de filas existentes. El recorrido gráfico en Windows marcó dos tablas, revisó el alcance y excluyó la tercera. [MySQL](../build/qa-closure-019147/mysql-native-final.log) · [MariaDB](../build/qa-closure-019147/mariadb-copy-native.log) · [Prueba gráfica](../build/qa-closure-019147/window-batch-final.log) |
| Reanudación | MySQL Community 8.4.13 con Connector/J 26.10.0 incluido y SQL Server LocalDB 17.0.4025.3 con JDBC 13.2.1.0 confirmaron 250 filas, reanudaron 352 y validaron 301 relaciones en cada ensayo. El origen fue SQLite y el ejecutor JDBC terminó después del commit. [MySQL](../build/qa-closure-019147/mysql-native-final.log) · [LocalDB](../build/qa-closure-019147/localdb-native.log) |
| Restauración, Guardian y promoción | PostgreSQL 16.9 con JDBC 42.7.14 y TLS local verificó restauración, reconexión, permisos de cuadrícula, aprobación vinculada a su sesión y promoción con roles de prueba. Otro ensayo conservó el destino tras un bloqueo o una dependencia que impedía reemplazarlo. [Restauración y promoción](../build/qa-closure-019147/postgres-restore-native.log) · [Reemplazo](../build/qa-closure-019147/postgres-copy-native.log) |
| Consultas y comparación | La batería de Windows ejercitó el catálogo, ejecución y cancelación, exportación en flujo de 25 005 filas y edición con selección del destino en un JOIN. El comparador de bases excluyó del SQL de sincronización las tablas parciales. El comparador reutilizable de tablas o consultas marcó el resultado parcial. [Batería de Windows](../build/qa-closure-019147/publish-verified.log) |
| Autenticidad local | `UpdateServiceTest` verificó un canal administrado con una clave efímera Ed25519. Se rechazaron pruebas ausentes, datos alterados, claves ajenas, caducidad, manifiestos para otro canal y retrocesos de versión o secuencia. Antes de descargar se vuelve a validar la prueba. [Configuración y formato](signing.md#autenticidad-del-manifiesto) |

## Comprobaciones reproducibles

- `./publish.ps1 -DesktopOnly` ejecuta `test.ps1` y genera los paquetes de escritorio con los nombres fijos de `dist`. [Registro de compilación y pruebas](../build/qa-closure-019147/publish-verified.log)
- `./tools/verify-release-artifacts.ps1 -Version 0.19.147 -DesktopOnly -CheckOnly` valida los manifiestos, tamaños y hashes. [SHA-256 de los paquetes](../dist/SHA256SUMS.txt) · [Informe de paquetes](../dist/publication-report.json)
- `TableCopyStagingTest`, `NativePostgresRestoreTest` y `SandboxProvidersTest` cubren los casos reproducidos fuera de la suite básica. Las pruebas usan un directorio temporal y comprueban la identidad del laboratorio antes de escribir. [Matriz de pruebas](TEST_MATRIX.md)
- `NativePostgresPerformanceProbe` comparó 0.19.146 y 0.19.147 con dos tandas de 20 muestras por escenario en orden inverso. El p95 del candidato en copia de 10 000 filas fue 879 y 687 ms, con un máximo de heap muestreado de 150,9 MiB. Se verificó cada copia por contenido. [Mediciones y condiciones](PERFORMANCE_BENCHMARKS.md)

## Archivos de escritorio verificados

Los nombres fijos de los seis paquetes se reutilizan en cada entrega. Los SHA-256 de esta tabla corresponden a 0.19.147. Se compararon las 1 196 entradas del JAR probado con las de los cinco paquetes de actualización y se comprobó el arranque del ZIP de Windows con su propio runtime. La prueba de actualización 0.19.146 → 0.19.147 aplicó los ZIP reales a una carpeta desechable y verificó el marcador interno, la ruta de relanzamiento y la limpieza. [Paquetes y arranque](../build/qa-closure-019147/final-verification.log) · [Transición en Windows](../build/qa-closure-019147/windows-transition.log)

| Paquete | SHA-256 |
|---|---|
| Windows x64 · [Instalador EXE](../dist/installer/AdisDB-setup.exe) | `96068318c70a1f55f16e0c49fc593496448a700e6acb7a8c41953d3bfb51c891` |
| Windows x64 · [ZIP portable](../dist/AdisDB-win64.zip) | `d5f2623f0be47b7a603c892476b71824de0d6eba6070e4f387125ce3df5020ae` |
| Linux x64 · [DEB](../dist/AdisDB-linux-x64.deb) | `114b5890df883e2992eb9786397e994b418349f7f77179e1c92c6868f86061f3` |
| Linux ARM64 · [DEB](../dist/AdisDB-linux-arm64.deb) | `60ce9b81f0dccd5d7c2fe624cbaec91be20a479bb743d26cca994925996d5b7f` |
| macOS Intel · [ZIP](../dist/AdisDB-macos-x64.zip) | `e42e8304fceae185b46afc4e2954571049f10822b75a4adb04e8920cb99f9c91` |
| macOS Apple Silicon · [ZIP](../dist/AdisDB-macos-arm64.zip) | `08891c4a33ce137cfc090ac9fa19ea7e002e29d78b104b019ce64835e41ee716` |

## Criterios para promover la entrega

| Pendiente | Evidencia requerida |
|---|---|
| Matriz nativa de la revisión candidata | Un flujo aislado con Docker verifica el proveedor MySQL corregido, Oracle Free y SQL Server de servidor en 0.19.147. Recuperación con 602 filas comparadas, clave compuesta y cero duplicados. Arranque nativo y regresiones de actualización y restauración en Linux x64/ARM64 y macOS Intel/Apple Silicon. |
| Instalación y actualización restringidas | Un usuario estándar de Windows instala o actualiza en su perfil y puede revertir un paquete fallido. En macOS y Linux se repite el recorrido sobre los paquetes de cada arquitectura y el inicio conserva el perfil anterior. |
| Promoción en staging externo | Entorno desechable autorizado con roles de lectura, DML y DDL. Verificar rechazo por permisos y deriva, pérdida de sesión y compensación. Registrar versión de servidor y resultado por rol. |
| Confianza de publicación | Aprovisionar una raíz de confianza, rotación de claves por roles, certificados Authenticode con sello de tiempo y Developer ID/notarización. Probar una clave revocada, firma alterada, metadatos caducados y retroceso antes de promover. |
| Paridad competitiva | Sincronización selectiva desde el comparador con bloqueo de resultados parciales, perfiles de transferencia con mapeos reutilizables, restauraciones programadas y resolución semántica por dialecto. [Comparación profesional](PROFESSIONAL_PARITY_MATRIX.md#comparación-por-flujo--adisdb-019147) |

[Estado de implementación](../IMPLEMENTATION_STATUS.md) ·
[Evaluación ponderada](../ADISDB_EXCELLENCE_SCORECARD.md) ·
[Matriz de pruebas](TEST_MATRIX.md)
