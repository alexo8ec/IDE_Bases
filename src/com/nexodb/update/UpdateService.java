package com.nexodb.update;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.function.IntConsumer;
import java.util.prefs.Preferences;

public final class UpdateService {
    public static final String CURRENT_VERSION = com.nexodb.util.AppVersion.current();
    private static final String OFFICIAL_REPOSITORY = "/alexo8ec/IDE_Bases";
    private static final String MANIFEST_PATH = "/dist/update-manifest.json";
    private static final URI OFFICIAL_MANIFEST = URI.create("https://raw.githubusercontent.com"
            + OFFICIAL_REPOSITORY + "/main" + MANIFEST_PATH);
    private static volatile String sessionManifestUrl = "";
    private static final long MAX_MANIFEST_BYTES = 1024 * 1024;
    private static final long MAX_PACKAGE_BYTES = 2L * 1024 * 1024 * 1024;

    public record UpdateInfo(String version, String downloadUrl, String sha256, String notes, long sizeBytes) {
        public UpdateInfo(String version, String downloadUrl, String sha256, String notes) {
            this(version, downloadUrl, sha256, notes, -1);
        }

        public UpdateInfo {
            if (sizeBytes != -1 && (sizeBytes <= 0 || sizeBytes > MAX_PACKAGE_BYTES)) {
                throw new IllegalArgumentException("El tamaño del paquete de actualización no es válido.");
            }
        }
    }

    public String getManifestUrl() {
        String configured = sessionManifestUrl;
        try {
            configured = settings().get("manifestUrl", configured).trim();
        } catch (SecurityException ignored) {
            // Algunas políticas corporativas bloquean el registro de Java.
            // La aplicación debe abrir igualmente y conservar el valor en esta sesión.
        }
        if (!configured.isBlank()) return configured;
        String systemValue = System.getProperty("nexodb.updateManifest", "").trim();
        if (!systemValue.isBlank()) return systemValue;
        return System.getenv().getOrDefault("NEXODB_UPDATE_URL", OFFICIAL_MANIFEST.toString()).trim();
    }

    public void setManifestUrl(String url) {
        String normalized = url == null ? "" : url.trim();
        if (!normalized.isBlank()) validateRemoteUri(URI.create(normalized), "El canal de actualizaciones");
        sessionManifestUrl = normalized;
        try {
            settings().put("manifestUrl", normalized);
        } catch (SecurityException ignored) {
            // Se mantiene para la sesión actual cuando Windows niega acceso al registro.
        }
    }

    public UpdateInfo check() throws Exception {
        String manifestUrl = getManifestUrl();
        if (manifestUrl.isBlank()) {
            throw new IllegalStateException("Todavía no se ha configurado el canal de actualizaciones.");
        }
        URI uri = canonicalManifestUri(URI.create(manifestUrl));
        String key = System.getProperty(SignedUpdateManifest.KEY_PROPERTY, "").trim();
        if (!key.isBlank()) return checkSignedManifest(uri, Path.of(key),
                com.nexodb.util.AppSettings.file().resolveSibling("update-trust"), java.time.Clock.systemUTC());
        try {
            return checkManifest(uri);
        } catch (MissingPlatformException missing) {
            if (!uri.equals(OFFICIAL_MANIFEST)) throw missing;
            // The two branch URLs can have different cached responses during publication.
            URI fresh = URI.create(OFFICIAL_MANIFEST.toString().replace("/main/", "/refs/heads/main/")
                    + "?installed=" + CURRENT_VERSION);
            return checkManifest(fresh);
        }
    }

    private UpdateInfo checkManifest(URI uri) throws Exception {
        UpdateInfo update = parseManifest(new String(readMetadata(uri, MAX_MANIFEST_BYTES), StandardCharsets.UTF_8));
        if (!"file".equalsIgnoreCase(uri.getScheme())) {
            validateRemoteUri(URI.create(update.downloadUrl()), "La descarga");
        }
        return update;
    }

    UpdateInfo checkSignedManifest(URI uri, Path key, Path state, java.time.Clock clock) throws Exception {
        URI proof = SignedUpdateManifest.proofUri(uri);
        return SignedUpdateManifest.verify(uri, readMetadata(uri, MAX_MANIFEST_BYTES),
                readMetadata(proof, SignedUpdateManifest.MAX_PROOF_BYTES), key, state, clock);
    }

    static URI canonicalManifestUri(URI uri) {
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getUserInfo() != null || uri.getPort() != -1
                || uri.getRawQuery() != null || uri.getRawFragment() != null) return uri;
        String path = uri.getRawPath();
        if (path == null || !path.regionMatches(true, 0, OFFICIAL_REPOSITORY + "/", 0, OFFICIAL_REPOSITORY.length() + 1)) return uri;
        String suffix = path.substring(OFFICIAL_REPOSITORY.length());
        if ("github.com".equalsIgnoreCase(uri.getHost()) && (suffix.equals("/releases/latest/download/update-manifest.json")
                || suffix.equals("/blob/main" + MANIFEST_PATH)
                || suffix.equals("/raw/main" + MANIFEST_PATH)
                || suffix.equals("/raw/refs/heads/main" + MANIFEST_PATH))) return OFFICIAL_MANIFEST;
        if ("raw.githubusercontent.com".equalsIgnoreCase(uri.getHost())
                && (suffix.equals("/main" + MANIFEST_PATH) || suffix.equals("/refs/heads/main" + MANIFEST_PATH))) {
            return OFFICIAL_MANIFEST;
        }
        return uri;
    }

    private byte[] readMetadata(URI uri, long maxBytes) throws Exception {
        if ("file".equalsIgnoreCase(uri.getScheme())) {
            try (InputStream input = Files.newInputStream(Path.of(uri))) {
                byte[] contents = input.readNBytes((int) maxBytes + 1);
                if (contents.length > maxBytes) throw new IOException("El manifiesto supera el tamaño permitido.");
                return contents;
            }
        }
        validateRemoteUri(uri, "El canal de actualizaciones");
        Path manifest = Files.createTempFile("nexodb-manifest-", ".json");
        try {
            com.nexodb.util.SecureDownload.fetch(uri, manifest, maxBytes, Duration.ofSeconds(25), null);
            return Files.readAllBytes(manifest);
        } finally { Files.deleteIfExists(manifest); }
    }

    private static final class MissingPlatformException extends IllegalStateException {
        MissingPlatformException(String message) { super(message); }
    }

    public Path download(UpdateInfo update, IntConsumer progress) throws Exception {
        Objects.requireNonNull(update, "update");
        if (!isNewer(update.version(), CURRENT_VERSION)) {
            throw new SecurityException("Se rechazó un paquete igual o anterior a la versión instalada de AdisDB.");
        }
        if (!System.getProperty(SignedUpdateManifest.KEY_PROPERTY, "").isBlank() && !update.equals(check())) {
            throw new SecurityException("La actualización firmada cambió desde la revisión. Vuelve a buscar actualizaciones.");
        }
        if (update.downloadUrl().isBlank()) throw new IllegalArgumentException("La actualización no contiene una URL de descarga.");
        if (!update.sha256().matches("(?i)[0-9a-f]{64}")) throw new IllegalArgumentException("El SHA-256 del paquete no es válido.");
        URI uri = URI.create(update.downloadUrl());
        long limit = update.sizeBytes() > 0 ? update.sizeBytes() : MAX_PACKAGE_BYTES;
        Path destination = Files.createTempFile("nexodb-update-", packageSuffix(uri));
        try {
            if ("file".equalsIgnoreCase(uri.getScheme())) {
                Path source = Path.of(uri);
                if (Files.size(source) > limit) throw new IOException("La descarga supera el tamaño permitido.");
                Files.copy(source, destination, StandardCopyOption.REPLACE_EXISTING);
            } else {
                validateRemoteUri(uri, "La descarga");
                com.nexodb.util.SecureDownload.fetch(uri, destination, limit, Duration.ofMinutes(5),
                        progress == null ? null : value -> progress.accept(Math.min(value, 99)));
            }
            long actualSize = Files.size(destination);
            if (actualSize <= 0 || actualSize > limit
                    || (update.sizeBytes() > 0 && actualSize != update.sizeBytes())) {
                throw new SecurityException("El tamaño del paquete no coincide con la actualización esperada.");
            }
            String actual = sha256(destination);
            if (!actual.equalsIgnoreCase(update.sha256())) {
                throw new SecurityException("El SHA-256 de la actualización no coincide. El archivo fue descartado.");
            }
            if (progress != null) progress.accept(100);
            return destination;
        } catch (Exception error) {
            Files.deleteIfExists(destination);
            throw error;
        }
    }

    public void launchInstaller(Path zip) throws IOException { launchInstaller(zip, ""); }

    public void launchInstaller(Path zip, String expectedVersion) throws IOException {
        if (!Files.isRegularFile(zip)) throw new IOException("No se encontró el paquete descargado.");
        String targetVersion = expectedVersion == null ? "" : expectedVersion.trim();
        if (!targetVersion.isEmpty() && !isNewer(targetVersion, CURRENT_VERSION)) {
            throw new SecurityException("La actualización debe ser posterior a la versión instalada de AdisDB.");
        }
        if (!canInstallInPlace()) {
            if (!java.awt.Desktop.isDesktopSupported() || !java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.OPEN)) {
                throw new IOException("Abre el paquete descargado con el instalador de tu sistema: " + zip);
            }
            java.awt.Desktop.getDesktop().open(zip.toFile());
            return;
        }
        if (!zip.toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
            java.awt.Desktop.getDesktop().open(zip.toFile());
            return;
        }
        if (platformKey().startsWith("macos-")) {
            launchMacInstaller(zip, targetVersion);
            return;
        }
        Path executable = currentWindowsExecutable().orElseThrow(() ->
                new IllegalStateException("No se pudo localizar la instalación portable de AdisDB. Abre el instalador descargado manualmente."));
        Path installDirectory = executable.getParent();
        if (installDirectory == null || !Files.isRegularFile(executable)) {
            throw new IllegalStateException("No se pudo localizar la instalación de AdisDB.");
        }

        Path script = Files.createTempFile("nexodb-updater-", ".ps1");
        Files.writeString(script, updaterScript(), StandardCharsets.UTF_8);
        new ProcessBuilder(
                "powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden",
                "-File", script.toString(),
                Long.toString(ProcessHandle.current().pid()),
                zip.toAbsolutePath().toString(),
                installDirectory.toString(),
                executable.toString(),
                targetVersion
        ).directory(Path.of(System.getProperty("java.io.tmpdir")).toFile())
                .redirectErrorStream(true).start();
    }

    private void launchMacInstaller(Path zip, String expectedVersion) throws IOException {
        Path application = currentMacApplication().orElseThrow(() ->
                new IllegalStateException("No se pudo localizar AdisDB.app. Abre el paquete descargado para instalarlo manualmente."));
        Path parent = application.getParent();
        if (parent == null || !Files.isWritable(parent)) {
            throw new IllegalStateException("macOS no permite reemplazar esta instalación sin autorización. Abre el paquete descargado y arrastra AdisDB.app a Aplicaciones.");
        }
        Path script = Files.createTempFile("adisdb-updater-", ".sh");
        Files.writeString(script, macUpdaterScript(), StandardCharsets.UTF_8);
        try {
            Files.setPosixFilePermissions(script, java.util.Set.of(
                    PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE));
        } catch (UnsupportedOperationException ignored) {
            // macOS admite permisos POSIX; este fallback mantiene comprobable el código en otros sistemas.
        }
        new ProcessBuilder(
                "/bin/sh", script.toString(),
                Long.toString(ProcessHandle.current().pid()),
                zip.toAbsolutePath().normalize().toString(),
                application.toString(),
                script.toString(),
                expectedVersion
        ).start();
    }

    public static String platformKey() {
        return platformKey(System.getProperty("os.name", ""), System.getProperty("os.arch", ""));
    }

    public static String platformKey(String os, String arch) {
        String name = os.toLowerCase(Locale.ROOT);
        String platform = name.startsWith("windows") ? "windows" : name.contains("mac") ? "macos"
                : name.contains("linux") ? "linux" : "unknown";
        String cpu = arch.toLowerCase(Locale.ROOT);
        String architecture = cpu.equals("aarch64") || cpu.equals("arm64") ? "arm64"
                : cpu.equals("amd64") || cpu.equals("x86_64") ? "x64" : cpu;
        return platform + "-" + architecture;
    }

    public static UpdateInfo parseManifest(String json) { return parseManifest(json, platformKey()); }

    public static UpdateInfo parseManifest(String json, String platform) {
        var root = com.nexodb.util.Json.object(json);
        String version = string(root, "version");
        if (!version.matches("[vV]?[0-9]+(?:\\.[0-9]+){1,3}")) throw new IllegalArgumentException("La versión del manifiesto no es válida.");
        java.util.Map<?, ?> asset = root;
        if (root.get("platforms") instanceof java.util.Map<?, ?> platforms) {
            if (!(platforms.get(platform) instanceof java.util.Map<?, ?> selected)) {
                throw new MissingPlatformException("Esta versión todavía no tiene un paquete para " + platform + ".");
            }
            asset = selected;
        } else if (!platform.startsWith("windows-")) {
            throw new MissingPlatformException("El canal solo contiene un paquete de Windows. Aún no hay una actualización para " + platform + ".");
        }
        String downloadUrl = string(asset, "downloadUrl");
        String sha256 = string(asset, "sha256").toLowerCase(Locale.ROOT);
        if (!sha256.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("El SHA-256 del manifiesto no es válido.");
        URI uri = URI.create(downloadUrl);
        if (!"file".equalsIgnoreCase(uri.getScheme())) com.nexodb.util.SecureDownload.validate(uri);
        return new UpdateInfo(version, downloadUrl, sha256, string(root, "notes"), manifestSize(asset));
    }

    private static long manifestSize(java.util.Map<?, ?> asset) {
        if (!asset.containsKey("sizeBytes")) return -1;
        if (asset.get("sizeBytes") instanceof BigDecimal size) {
            try {
                long bytes = size.longValueExact();
                if (bytes > 0 && bytes <= MAX_PACKAGE_BYTES) return bytes;
            } catch (ArithmeticException ignored) { }
        }
        throw new IllegalArgumentException("El tamaño del paquete de actualización no es válido.");
    }

    private static String string(java.util.Map<?, ?> object, String key) {
        Object value = object.get(key);
        if (value == null) return "";
        if (!(value instanceof String text)) throw new IllegalArgumentException("El campo " + key + " debe ser texto.");
        return text;
    }

    private static String packageSuffix(URI uri) {
        String path = uri.getPath().toLowerCase(Locale.ROOT);
        for (String suffix : new String[]{".zip", ".dmg", ".pkg", ".deb", ".rpm", ".tar.gz"}) {
            if (path.endsWith(suffix)) return suffix;
        }
        throw new IllegalArgumentException("El formato del paquete de actualización no está admitido.");
    }

    public static boolean canInstallInPlace() {
        String platform = platformKey();
        if (platform.startsWith("windows-")) return currentWindowsExecutable().isPresent();
        if (platform.startsWith("macos-")) {
            return currentMacApplication().filter(path -> path.getParent() != null && Files.isWritable(path.getParent())).isPresent();
        }
        return false;
    }

    /** Locate the real app image even when the launcher did not expose jpackage.app-path. */
    static java.util.Optional<Path> currentWindowsExecutable() {
        String configured=System.getProperty("jpackage.app-path", "").trim();
        if(!configured.isBlank()) {
            Path candidate=Path.of(configured).toAbsolutePath().normalize();
            if(Files.isRegularFile(candidate))return java.util.Optional.of(candidate);
        }
        try {
            URI source=UpdateService.class.getProtectionDomain().getCodeSource().getLocation().toURI();
            if("file".equalsIgnoreCase(source.getScheme())) {
                Path current=Path.of(source).toAbsolutePath().normalize();
                if(Files.isRegularFile(current))current=current.getParent();
                while(current!=null){
                    for(String name:java.util.List.of("AdisDB.exe","NexoDB Studio.exe")){
                        Path candidate=current.resolve(name);
                        if(Files.isRegularFile(candidate))return java.util.Optional.of(candidate);
                    }
                    current=current.getParent();
                }
            }
        } catch(Exception ignored) { }
        return java.util.Optional.empty();
    }

    static java.util.Optional<Path> findMacApplication(Path location) {
        if (location == null) return java.util.Optional.empty();
        Path current = location.toAbsolutePath().normalize();
        if (Files.isRegularFile(current)) current = current.getParent();
        while (current != null) {
            String name = current.getFileName() == null ? "" : current.getFileName().toString();
            if (name.equalsIgnoreCase("AdisDB.app") || name.equalsIgnoreCase("NexoDB Studio.app")) {
                return java.util.Optional.of(current);
            }
            current = current.getParent();
        }
        return java.util.Optional.empty();
    }

    private static java.util.Optional<Path> currentMacApplication() {
        String packagedExecutable = System.getProperty("jpackage.app-path", "").trim();
        if (!packagedExecutable.isBlank()) {
            java.util.Optional<Path> found = findMacApplication(Path.of(packagedExecutable));
            if (found.isPresent()) return found;
        }
        try {
            URI source = UpdateService.class.getProtectionDomain().getCodeSource().getLocation().toURI();
            if ("file".equalsIgnoreCase(source.getScheme())) return findMacApplication(Path.of(source));
        } catch (Exception ignored) {
            // La instalación manual seguirá disponible si una política impide consultar CodeSource.
        }
        return java.util.Optional.empty();
    }

    public static String explainError(Throwable error) {
        while ((error instanceof java.util.concurrent.ExecutionException || error instanceof java.util.concurrent.CompletionException)
                && error.getCause() != null) error = error.getCause();
        if (error instanceof com.nexodb.util.SecureDownload.HttpStatusException http) {
            if (http.status() == 404) return com.nexodb.util.I18n.tr("El canal de actualizaciones no está disponible (HTTP 404). El manifiesto debe estar publicado y ser accesible sin iniciar sesión. Revisa la dirección en Ayuda → Canal de actualizaciones.");
            if (http.status() == 403 || http.status() == 429) return com.nexodb.util.I18n.tr("El servidor de actualizaciones ha limitado el acceso. Inténtalo más tarde o revisa el canal configurado.");
            return com.nexodb.util.I18n.tr("El servidor de actualizaciones respondió HTTP %s. Inténtalo más tarde.", http.status());
        }
        if (com.nexodb.util.SecureDownload.isTlsFailure(error)) {
            return com.nexodb.util.I18n.tr("No se pudo establecer una conexión HTTPS segura para buscar actualizaciones.\nSe intentaron Java, TLS 1.2 y la conexión del sistema. Revisa el proxy o los certificados de tu red e inténtalo de nuevo.");
        }
        if (error instanceof java.net.ConnectException || error instanceof java.net.UnknownHostException
                || error instanceof java.net.http.HttpTimeoutException) {
            return com.nexodb.util.I18n.tr("No se pudo contactar con el servidor de actualizaciones. Revisa tu conexión a Internet e inténtalo de nuevo.");
        }
        return error.getMessage() == null ? error.toString() : com.nexodb.util.I18n.tr(error.getMessage());
    }

    public static boolean isNewer(String candidate, String current) {
        int[] left = versionParts(candidate);
        int[] right = versionParts(current);
        for (int index = 0; index < Math.max(left.length, right.length); index++) {
            int a = index < left.length ? left[index] : 0;
            int b = index < right.length ? right[index] : 0;
            if (a != b) return a > b;
        }
        return false;
    }

    private static int[] versionParts(String version) {
        String clean = version == null ? "" : version.trim().replaceFirst("^[vV]", "");
        String[] pieces = clean.split("[-+]", 2)[0].split("\\.");
        int[] values = new int[pieces.length];
        try {
            for (int index = 0; index < pieces.length; index++) values[index] = Integer.parseInt(pieces[index]);
        } catch (NumberFormatException error) {
            throw new IllegalArgumentException("Versión no válida: " + version, error);
        }
        return values;
    }

    private static void validateRemoteUri(URI uri, String label) {
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException(label + " debe usar HTTPS.");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new IllegalArgumentException(label + " no contiene un servidor válido.");
        }
    }

    private static Preferences settings() {
        return Preferences.userRoot().node("com/nexodb/studio/updater");
    }

    private static String sha256(Path file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = Files.newInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) >= 0) digest.update(buffer, 0, read);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static String updaterScript() { return updaterScript(""); }
    private static String updaterScript(String expectedVersion) {
        return """
                param(
                    [Parameter(Mandatory=$true)][long]$ProcessIdToWait,
                    [Parameter(Mandatory=$true)][string]$ZipPath,
                    [Parameter(Mandatory=$true)][string]$InstallDirectory,
                    [Parameter(Mandatory=$true)][string]$ExecutablePath,
                    [string]$ExpectedVersion = '',
                    [switch]$ElevatedRetry
                )
                $ErrorActionPreference = 'Stop'
                $logPath = Join-Path ([IO.Path]::GetTempPath()) 'AdisDB-update.log'
                function Write-UpdateLog([string]$Message) {
                    try { Add-Content -LiteralPath $logPath -Value (('[{0}] {1}' -f (Get-Date -Format s),$Message)) -Encoding UTF8 } catch { }
                }
                function Start-OriginalApplication {
                    try {
                        if (Test-Path -LiteralPath $ExecutablePath -PathType Leaf) {
                            Start-Process -FilePath $ExecutablePath -WorkingDirectory (Split-Path -Parent $ExecutablePath) | Out-Null
                        }
                    } catch { Write-UpdateLog ('No se pudo reabrir la version anterior: ' + $_.Exception.Message) }
                }
                function Invoke-WithRetry([scriptblock]$Action,[string]$Operation) {
                    $last = $null
                    for ($attempt = 1; $attempt -le 24; $attempt++) {
                        try { & $Action; return } catch {
                            $last = $_
                            Write-UpdateLog ($Operation + ' intento ' + $attempt + ': ' + $_.Exception.Message)
                            Start-Sleep -Milliseconds ([Math]::Min(2500,150 + ($attempt * 150)))
                        }
                    }
                    if ($last) { throw $last }
                    throw ('No se pudo completar: ' + $Operation)
                }
                Write-UpdateLog ('Inicio. Version esperada: ' + $ExpectedVersion + '; instalacion: ' + $InstallDirectory)
                $process = Get-Process -Id $ProcessIdToWait -ErrorAction SilentlyContinue
                if ($process) { Wait-Process -Id $ProcessIdToWait -ErrorAction SilentlyContinue }
                # El lanzador nativo de jpackage puede tardar un poco más que la JVM
                # en liberar AdisDB.exe. Esperamos antes de mover la carpeta instalada.
                Start-Sleep -Milliseconds 1200
                $temporaryRoot = [IO.Path]::GetFullPath([IO.Path]::GetTempPath())
                # Nunca mantengas la carpeta instalada como directorio actual:
                # Windows no permite moverla mientras este proceso la está usando.
                Set-Location -LiteralPath $temporaryRoot
                # Keep the staging segment short for Windows PowerShell installations with legacy path limits.
                $stage = [IO.Path]::GetFullPath((Join-Path $temporaryRoot ('AdisDB-' + [IO.Path]::GetRandomFileName())))
                if (-not $stage.StartsWith($temporaryRoot.TrimEnd([IO.Path]::DirectorySeparatorChar) + [IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase)) { throw 'Unsafe updater staging path' }
                $install = [IO.Path]::GetFullPath($InstallDirectory)
                $parent = [IO.Path]::GetFullPath((Split-Path -Parent $install))
                if (-not (Test-Path -LiteralPath $install -PathType Container) -or -not (Test-Path -LiteralPath $parent -PathType Container)) { throw 'La instalación actual no es válida.' }
                $backup = Join-Path $parent ('.AdisDB-backup-' + [IO.Path]::GetRandomFileName())
                if (-not $backup.StartsWith($parent.TrimEnd([IO.Path]::DirectorySeparatorChar) + [IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase)) { throw 'Unsafe updater backup path' }
                $movedToBackup = $false
                $installed = $false
                New-Item -ItemType Directory -Path $stage | Out-Null
                try {
                    $probe = Join-Path $install ('.adisdb-write-' + [guid]::NewGuid().ToString('N'))
                    try {
                        New-Item -ItemType File -Path $probe -Force | Out-Null
                        Remove-Item -LiteralPath $probe -Force -ErrorAction SilentlyContinue
                    } catch {
                        if (-not $ElevatedRetry) {
                            $arguments = @('-NoProfile','-ExecutionPolicy','Bypass','-WindowStyle','Hidden','-File',('"' + $PSCommandPath + '"'),$ProcessIdToWait,('"' + $ZipPath + '"'),('"' + $InstallDirectory + '"'),('"' + $ExecutablePath + '"'),('"' + $ExpectedVersion + '"'),'-ElevatedRetry')
                            Write-UpdateLog 'La carpeta no permite escritura; solicitando elevacion de Windows.'
                            Start-Process -FilePath 'powershell.exe' -Verb RunAs -ArgumentList $arguments -WorkingDirectory $temporaryRoot -WindowStyle Hidden | Out-Null
                            exit 0
                        }
                        throw
                    }
                    Add-Type -AssemblyName System.IO.Compression.FileSystem
                    [IO.Compression.ZipFile]::ExtractToDirectory($ZipPath, $stage)
                    $candidate = Join-Path $stage 'AdisDB.exe'
                    if (-not (Test-Path -LiteralPath $candidate -PathType Leaf)) { $candidate = Join-Path $stage 'NexoDB Studio.exe' }
                    if (-not (Test-Path -LiteralPath $candidate -PathType Leaf)) { throw 'El paquete no contiene un lanzador válido de AdisDB.' }
                    if (-not [string]::IsNullOrWhiteSpace($ExpectedVersion)) {
                        $versionFile = Join-Path $stage 'app\\adisdb-version.txt'
                        if (-not (Test-Path -LiteralPath $versionFile -PathType Leaf)) { throw 'El paquete no contiene el marcador de versión de AdisDB.' }
                        $packagedVersion = (Get-Content -LiteralPath $versionFile -Raw).Trim()
                        if ($packagedVersion -ne $ExpectedVersion) { throw "El paquete contiene AdisDB $packagedVersion y se esperaba $ExpectedVersion." }
                    }
                    Invoke-WithRetry { Move-Item -LiteralPath $install -Destination $backup -Force } 'Mover la instalación anterior'
                    $movedToBackup = $true
                    Invoke-WithRetry { New-Item -ItemType Directory -Path $install -Force | Out-Null } 'Crear la instalación nueva'
                    Invoke-WithRetry { Copy-Item -Path (Join-Path $stage '*') -Destination $install -Recurse -Force } 'Copiar la actualización'
                    $installedMarker = Join-Path $install 'app\\adisdb-version.txt'
                    if (-not [string]::IsNullOrWhiteSpace($ExpectedVersion)) {
                        if (-not (Test-Path -LiteralPath $installedMarker -PathType Leaf)) { throw 'La instalación nueva no contiene el marcador de versión.' }
                        $installedVersion = (Get-Content -LiteralPath $installedMarker -Raw).Trim()
                        if ($installedVersion -ne $ExpectedVersion) { throw "La instalación quedó en AdisDB $installedVersion y se esperaba $ExpectedVersion." }
                    }
                    $requestedLauncher = Split-Path -Leaf $ExecutablePath
                    $nextExecutable = Join-Path $install $requestedLauncher
                    if (-not (Test-Path -LiteralPath $nextExecutable -PathType Leaf)) { $nextExecutable = Join-Path $install 'AdisDB.exe' }
                    if (-not (Test-Path -LiteralPath $nextExecutable -PathType Leaf)) { $nextExecutable = Join-Path $install 'NexoDB Studio.exe' }
                    if (-not (Test-Path -LiteralPath $nextExecutable)) { $nextExecutable = $ExecutablePath }
                    $newProcess = Start-Process -FilePath $nextExecutable -WorkingDirectory $install -PassThru
                    Start-Sleep -Milliseconds 1800
                    if ($newProcess.HasExited) { throw ('La nueva version se cerro al iniciar (codigo ' + $newProcess.ExitCode + ').') }
                    Write-UpdateLog ('Actualizacion instalada y relanzada: ' + $nextExecutable)
                    $installed = $true
                } catch {
                    Write-UpdateLog ('Fallo: ' + $_.Exception.Message)
                    if ($movedToBackup) {
                        Remove-Item -LiteralPath $install -Recurse -Force -ErrorAction SilentlyContinue
                        if (Test-Path -LiteralPath $backup -PathType Container) { Move-Item -LiteralPath $backup -Destination $install -Force }
                    }
                    Start-OriginalApplication
                    throw
                }
                finally {
                    Remove-Item -LiteralPath $stage -Recurse -Force -ErrorAction SilentlyContinue
                    if ($installed) {
                        Remove-Item -LiteralPath $backup -Recurse -Force -ErrorAction SilentlyContinue
                        Remove-Item -LiteralPath $ZipPath -Force -ErrorAction SilentlyContinue
                        Remove-Item -LiteralPath $PSCommandPath -Force -ErrorAction SilentlyContinue
                    }
                }
                """;
    }

    private static String macUpdaterScript() {
        return """
                #!/bin/sh
                set -eu
                process_id="$1"
                package="$2"
                application="$3"
                updater="$4"
                expected_version="$5"
                case "$application" in
                  /*/AdisDB.app|/*/NexoDB\\ Studio.app) ;;
                  *) printf '%s\n' 'Unsafe AdisDB application path' >&2; exit 2 ;;
                esac
                while /bin/kill -0 "$process_id" 2>/dev/null; do /bin/sleep 1; done
                temporary_root=${TMPDIR:-/tmp}
                stage=$(/usr/bin/mktemp -d "$temporary_root/AdisDB-update.XXXXXX")
                backup="$(/usr/bin/dirname "$application")/.AdisDB-backup-$$.app"
                installed=false
                cleanup() {
                  /bin/rm -rf "$stage" "$package" "$updater" 2>/dev/null || true
                  if [ "$installed" = true ]; then
                    /bin/rm -rf "$backup" 2>/dev/null || true
                  elif [ ! -e "$application" ] && [ -e "$backup" ]; then
                    /bin/mv "$backup" "$application" 2>/dev/null || true
                  fi
                }
                trap cleanup EXIT HUP INT TERM
                /usr/bin/ditto -x -k "$package" "$stage"
                candidate="$stage/AdisDB.app"
                [ -x "$candidate/Contents/MacOS/AdisDB" ] || { printf '%s\n' 'Invalid AdisDB macOS package' >&2; exit 3; }
                if [ -n "$expected_version" ]; then
                  bundle_version=$(/usr/libexec/PlistBuddy -c 'Print :CFBundleShortVersionString' "$candidate/Contents/Info.plist") || exit 3
                  [ "$bundle_version" = "$expected_version" ] || exit 3
                fi
                [ ! -e "$backup" ] || { printf '%s\n' 'Unsafe existing updater backup' >&2; exit 4; }
                /bin/mv "$application" "$backup"
                if /bin/mv "$candidate" "$application"; then
                  if /usr/bin/open "$application"; then
                    installed=true
                  else
                    /bin/mv "$application" "$candidate" &&
                      /bin/mv "$backup" "$application" &&
                      /usr/bin/open "$application"
                    exit 6
                  fi
                else
                  /bin/mv "$backup" "$application" 2>/dev/null || true
                  exit 5
                fi
                """;
    }
}

