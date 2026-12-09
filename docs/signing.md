# Firma de las distribuciones

Los paquetes generados sin certificados son compilaciones sin firma. Cambiar el nombre, icono o compresión no los convierte en software de un editor verificado. Tampoco se debe desactivar SmartScreen, Gatekeeper o el antivirus para publicar el producto.

Una advertencia de editor desconocido no equivale a una detección de malware con un nombre de amenaza. Si existe una detección concreta, conserva su texto, el archivo afectado y su SHA-256: hay que investigar esa detección y, si corresponde, solicitar al fabricante una revisión de falso positivo. No hay una opción de compilación que garantice cero alertas de todos los antivirus.

## Windows

Se necesita un certificado de **firma de código** emitido por una autoridad de confianza, con la clave privada accesible en el almacén personal del usuario, y SignTool del Windows SDK. La huella del certificado es pública; las claves privadas y PIN no se guardan en el repositorio ni en los argumentos del script.

```powershell
$env:NEXODB_SIGN_CERT_THUMBPRINT = 'HUELLA_DEL_CERTIFICADO_INSTALADO'
.\installer.ps1 -RequireSigning -DownloadBaseUrl 'https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist'
# Entrega de escritorio con firma Authenticode obligatoria en Windows.
.\publish.ps1 -DesktopOnly -RequireWindowsSigning
```

El modo `-RequireSigning` falla antes de compilar si falta el certificado. Si se proporciona una huella, valida su uso, vigencia y cadena de confianza. Firma el lanzador de la aplicación antes de comprimir el portable; el EXE instalador se construye a partir de esa misma imagen, conservando el lanzador firmado, y se firma también. Verifica Authenticode y el sello de tiempo RFC 3161/SHA-256. Los hashes se calculan después de firmar.

```powershell
.\tools\verify-release-artifacts.ps1 -DesktopOnly -CheckOnly -RequireWindowsSigning
```

La verificación posterior comprueba la firma y el sello de tiempo del instalador estable y del lanzador extraído del ZIP. Ambos deben compartir la identidad del editor.

La firma permite identificar al editor y verificar integridad. **SmartScreen puede advertir incluso con una firma válida mientras se forma reputación.** Un certificado EV tampoco garantiza evitar esa advertencia. Consulta la documentación de [reputación de SmartScreen](https://learn.microsoft.com/en-us/windows/apps/package-and-deploy/smartscreen-reputation) y de [SignTool](https://learn.microsoft.com/en-us/windows/win32/seccrypto/signtool).

## macOS

Se necesita un Mac con JDK 17 de la arquitectura de destino, herramientas de Xcode, una identidad **Developer ID Application** válida en el llavero y un perfil de `notarytool` configurado localmente. Para un instalador PKG se necesita además Developer ID Installer; este proceso produce una aplicación ZIP y no utiliza PKG.

```sh
export NEXODB_MAC_SIGN_USER='Nombre del titular o equipo (TEAMID)'
export NEXODB_NOTARY_PROFILE='perfil-guardado-en-el-llavero'
bash tools/package-macos-signed.sh
```

El script construye un lanzador nativo con `jpackage`, firma la aplicación y sus componentes Java, verifica la firma, solicita notarización a Apple y exige el estado `Accepted`. Luego adjunta el ticket con `stapler`, lo valida y comprueba la aplicación con `spctl`. Solo después crea el ZIP final y su SHA-256 en `dist`. Se ejecuta por separado con un JDK Intel y otro ARM64; el nombre del ZIP refleja la arquitectura del JDK.

El ZIP firmado contiene la aplicación para arrastrarla a Aplicaciones. No distribuye un instalador de Terminal ni elimina cuarentena o altera las políticas de seguridad. Los paquetes ensamblados desde Windows con `tools/package-platforms.py` permanecen sin firma; no sustituyen este proceso de publicación.

### Estado de la automatización

El repositorio incluye el script de firma y notarización para Mac. La matriz de GitHub
comprueba el arranque de los paquetes de escritorio. La incorporación de certificados de
Apple y notarización al flujo remoto sigue pendiente.

Mantén el certificado y las credenciales de Apple en el llavero del equipo de firma o en
el almacén de secretos del entorno de entrega.

Referencias: [Developer ID](https://developer.apple.com/developer-id/), [notarización de Apple](https://developer.apple.com/documentation/security/notarizing-macos-software-before-distribution) y [firma de paquetes Java](https://docs.oracle.com/en/java/javase/17/jpackage/support-application-features.html).

## Publicación

Conserva la misma identidad de editor entre versiones. Genera el manifiesto de actualización después de obtener los archivos definitivos firmados y notarizados, usando sus hashes finales. Una descarga íntegra por HTTPS y SHA-256 comprueba el archivo esperado; no reemplaza la firma del editor ni la notarización.

## Autenticidad del manifiesto

El actualizador limita el tamaño de cada descarga, compara la longitud declarada y
el SHA-256, y rechaza instalar una versión igual o anterior. El tamaño es opcional en
manifiestos históricos. En macOS se comprueba además la versión dentro de la aplicación.

### Canal administrado con una clave de confianza

AdisDB 0.19.147 permite exigir una prueba Ed25519 mediante la propiedad de JVM
`-Dnexodb.updateTrustedKey=<ruta-a-clave-publica.der>`. El administrador distribuye
la clave pública X.509 SubjectPublicKeyInfo en DER por un medio independiente del
canal de actualizaciones. El cliente obtiene `update-manifest.json.proof` junto al
manifiesto. Con la clave configurada, una prueba ausente, inválida o caducada
bloquea la comprobación y la descarga. La URL fija del canal forma parte de la firma.

La prueba es un JSON con `payload` y `signature` en Base64 estándar. Se firma con
Ed25519 la secuencia exacta de bytes UTF-8 de `payload`. El documento interno lleva
`format` igual a `adisdb-update-v1`, `channel` con la URL canónica del manifiesto,
`issued` y `expires` en UTC (máximo 30 días entre ambas), una `sequence` entera
positiva creciente, `length` en bytes y `sha256` hexadecimal en minúsculas.
El manifiesto firmado identifica cada paquete por SHA-256 y, cuando está presente,
tamaño. Cada renovación usa una secuencia superior aunque el paquete sea el mismo.
El cliente registra la mayor secuencia y versión que aceptó en `update-trust`,
junto a sus preferencias, y vuelve a validar el manifiesto antes de descargar.

### Crear la prueba de firma

El firmante usa Java 17 y se ejecuta fuera del servidor de descargas. Requiere una
clave Ed25519 privada PKCS#8 en DER y la clave pública correspondiente en DER SPKI.
Conserva la clave privada fuera del repositorio. Usa un directorio de salida nuevo
en cada ceremonia y el siguiente número de secuencia asignado a ese canal.

```powershell
java -cp build/nexodb-studio.jar com.nexodb.update.UpdateManifestSigner `
  ruta/al/candidato/update-manifest.json `
  https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/update-manifest.json `
  1 7 ruta/privada/ed25519-pkcs8.der ruta/publica/ed25519-spki.der `
  ruta/al/candidato/update-manifest.json.proof
```

El ejemplo usa la secuencia inicial y siete días de vigencia. El comando firma
los bytes exactos del manifiesto, comprueba la correspondencia de las claves
y protege una prueba existente contra sobrescritura. Distribuye la clave pública
por un medio independiente y publica la prueba junto al manifiesto al que
corresponde. Los clientes administrados deben tener instalada la clave de confianza
para exigir esta comprobación.

`UpdateServiceTest` genera claves efímeras y demuestra la aceptación de la
firma válida y el rechazo de alteraciones, otro canal, expiración, firma ajena
y retrocesos. El canal público sigue usando HTTPS y SHA-256. Quedan pendientes
la autoridad de publicación, el aprovisionamiento de una raíz pública y la
rotación mediante los roles `root`, `timestamp`, `snapshot` y `targets`.
[Especificación de The Update Framework](https://theupdateframework.github.io/specification/latest/).

Cada entrega genera `dist/security-manifest.json`. El informe registra hashes, estado Authenticode, identidad pública del firmante y presencia del sello de tiempo, sin incluir claves privadas. En Windows, `-RequireWindowsSigning` impide terminar una publicación si el instalador o el lanzador no tienen una firma válida. La firma y notarización de macOS deben verificarse en un Mac mediante el flujo documentado; nunca se infieren a partir del nombre del archivo.
