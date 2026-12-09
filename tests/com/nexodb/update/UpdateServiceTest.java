package com.nexodb.update;

import com.nexodb.util.Json;
import com.nexodb.util.SecureDownload;
import java.nio.file.*;
import java.net.URI;
import java.security.MessageDigest;
import java.util.*;

public final class UpdateServiceTest {
    public static void main(String[] args) throws Exception {
        equal(Files.readString(Path.of("VERSION")).trim(), UpdateService.CURRENT_VERSION);
        if (args.length > 0 && args[0].equals("--live-check")) {
            UpdateService.UpdateInfo info = new UpdateService().check();
            System.out.println("Live update channel: " + info.version() + " / " + UpdateService.platformKey());
            return;
        }
        if (args.length == 2 && args[0].equals("--verify-release")) {
            verifyRelease(Path.of(args[1]).toAbsolutePath());
            return;
        }
        if (args.length == 3 && args[0].equals("--rehearse-signing")) {
            rehearseSigning(Path.of(args[1]).toRealPath(), Files.createDirectory(Path.of(args[2]).toAbsolutePath()));
            return;
        }
        if (args.length == 3 && args[0].equals("--verify-windows-transition")) {
            verifyWindowsTransition(Path.of(args[1]).toRealPath(), Path.of(args[2]).toRealPath());
            return;
        }
        if (args.length == 4 && args[0].equals("--verify-macos-transition")) {
            verifyMacTransition(Path.of(args[1]).toRealPath(), Path.of(args[2]).toRealPath(), args[3]);
            return;
        }
        equal("windows-x64", UpdateService.platformKey("Windows 11", "amd64"));
        equal("macos-arm64", UpdateService.platformKey("Mac OS X", "aarch64"));
        equal("linux-x64", UpdateService.platformKey("Linux", "x86_64"));
        equal("linux-arm64", UpdateService.platformKey("Linux", "arm64"));
        verifyManifestLinks();
        verifySignedManifest();
        equal(Path.of("/Users/test/Applications/AdisDB.app").toAbsolutePath().normalize(),
                UpdateService.findMacApplication(Path.of("/Users/test/Applications/AdisDB.app/Contents/Resources/app/nexodb-studio.jar")).orElseThrow());
        equal(Path.of("/Applications/NexoDB Studio.app").toAbsolutePath().normalize(),
                UpdateService.findMacApplication(Path.of("/Applications/NexoDB Studio.app/Contents/MacOS/NexoDB Studio")).orElseThrow());
        equal(true, UpdateService.findMacApplication(Path.of("/Users/test/not-adisdb/app.jar")).isEmpty());
        String checksum = "a".repeat(64);
        String manifest = """
            {"version":"1.2.3","notes":"English\\nEspa\\u00f1ol","platforms":{
              "windows-x64":{"downloadUrl":"https://example.com/win.zip","sha256":"%s"},
              "linux-x64":{"downloadUrl":"https://example.com/linux.deb","sha256":"%s"},
              "macos-arm64":{"downloadUrl":"https://example.com/mac.dmg","sha256":"%s"}}}
            """.formatted(checksum, "b".repeat(64), "c".repeat(64));
        equal("https://example.com/linux.deb", UpdateService.parseManifest(manifest, "linux-x64").downloadUrl());
        equal("c".repeat(64), UpdateService.parseManifest(manifest, "macos-arm64").sha256());
        equal("English\nEspañol", UpdateService.parseManifest(manifest, "windows-x64").notes());
        rejects(() -> UpdateService.parseManifest(manifest, "macos-x64"));
        String legacy = "{\"version\":\"1.0.0\",\"downloadUrl\":\"https://example.com/win.zip\",\"sha256\":\"" + checksum + "\"}";
        equal(checksum, UpdateService.parseManifest(legacy, "windows-x64").sha256());
        equal(-1L, UpdateService.parseManifest(legacy, "windows-x64").sizeBytes());
        equal(30L, UpdateService.parseManifest(legacy.replace("{", "{\"sizeBytes\":30,"), "windows-x64").sizeBytes());
        for (String invalidSize : List.of("0", "-1", "1.5", "\"30\"", "2147483649", "null")) {
            rejects(() -> UpdateService.parseManifest(legacy.replace("{", "{\"sizeBytes\":" + invalidSize + ","), "windows-x64"));
        }
        rejects(() -> UpdateService.parseManifest(legacy, "linux-x64"));
        rejects(() -> UpdateService.parseManifest(legacy.replace(checksum, "bad"), "windows-x64"));
        rejects(() -> UpdateService.parseManifest(legacy.replace("1.0.0", "../bad"), "windows-x64"));
        rejects(() -> UpdateService.parseManifest(legacy.replace("https:", "http:"), "windows-x64"));
        rejects(() -> Json.object("{\"version\":\"1\",\"version\":\"2\"}"));
        rejects(() -> Json.object("{\"version\":\"1\",}"));
        rejects(() -> Json.object("{} trailing"));
        rejects(() -> SecureDownload.validate(URI.create("http://example.com/file")));
        rejects(() -> SecureDownload.validate(URI.create("https://user:password@example.com/file")));
        String message = UpdateService.explainError(new javax.net.ssl.SSLHandshakeException("handshake_failure"));
        if (message.contains("Received fatal alert") || !message.contains("HTTPS")) throw new AssertionError(message);
        if (!UpdateService.explainError(new SecureDownload.HttpStatusException(404)).contains("404")) throw new AssertionError("Missing channel must have a useful explanation");

        Path source = Files.createTempFile("nexodb-test-update-", ".zip");
        try {
            Files.writeString(source, "verified update payload");
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(source)));
            long size = Files.size(source);
            UpdateService service = new UpdateService();
            Path downloaded = service.download(new UpdateService.UpdateInfo("1.2.3", source.toUri().toString(), hash, "", size), null);
            try { equal(Files.readString(source), Files.readString(downloaded)); }
            finally { Files.delete(downloaded); }
            Set<Path> before = tempUpdates();
            rejects(() -> service.download(new UpdateService.UpdateInfo("1.2.3", source.toUri().toString(), "0".repeat(64), ""), null));
            rejects(() -> service.download(new UpdateService.UpdateInfo("1.2.3", source.toUri().toString(), hash, "", size + 1), null));
            rejects(() -> service.download(new UpdateService.UpdateInfo("1.2.3", source.toUri().toString(), hash, "", size - 1), null));
            rejects(() -> service.download(new UpdateService.UpdateInfo("0.1.0", source.toUri().toString(), hash, "", size), null));
            rejects(() -> service.download(new UpdateService.UpdateInfo(UpdateService.CURRENT_VERSION, source.toUri().toString(), hash, "", size), null));
            rejects(() -> service.launchInstaller(source, UpdateService.CURRENT_VERSION));
            equal(before, tempUpdates());
        } finally { Files.deleteIfExists(source); }
        if (System.getProperty("os.name", "").startsWith("Windows")) {
            verifyRebrandUpdater();
            verifyWindowsRollback();
        }
        verifyMacUpdater();
        System.out.println("UpdateServiceTest: OK (multi-platform manifests, hashes and Windows/macOS in-place updaters)");
    }

    private static void verifyManifestLinks() {
        String github = "https://github.com/alexo8ec/IDE_Bases";
        String raw = "https://raw.githubusercontent.com/alexo8ec/IDE_Bases";
        String suffix = "/dist/update-manifest.json";
        URI official = URI.create(raw + "/main" + suffix);
        for (String alias : List.of(github + "/releases/latest/download/update-manifest.json",
                github + "/blob/main" + suffix, github + "/raw/refs/heads/main" + suffix,
                raw + "/refs/heads/main" + suffix, official.toString())) {
            equal(official, UpdateService.canonicalManifestUri(URI.create(alias)));
        }
        for (String unchanged : List.of(raw + "/main/dist/channels/beta/update-manifest.json",
                github + "/releases/download/v0.10.4/update-manifest.json",
                "https://update.example.com" + suffix, official + "?mirror=1",
                "https://other@github.com/alexo8ec/IDE_Bases/releases/latest/download/update-manifest.json")) {
            URI uri = URI.create(unchanged);
            equal(uri, UpdateService.canonicalManifestUri(uri));
        }
    }

    private static void verifyRelease(Path manifestPath) throws Exception {
        String manifest = Files.readString(manifestPath);
        String version = UpdateService.CURRENT_VERSION;
        Map<String, String> suffixes = Map.of("windows-x64", "win64.zip", "linux-x64", "linux-x64.deb",
                "linux-arm64", "linux-arm64.deb", "macos-x64", "macos-x64.zip", "macos-arm64", "macos-arm64.zip");
        var updater = new UpdateService();
        for (var platform : suffixes.entrySet()) {
            var asset = UpdateService.parseManifest(manifest, platform.getKey());
            equal(version, asset.version());
            String filename = Path.of(URI.create(asset.downloadUrl()).getPath()).getFileName().toString();
            if (!filename.equals("AdisDB-" + platform.getValue())
                    && !filename.equals("AdisDB-" + version + "-" + platform.getValue())) {
                throw new AssertionError("Unexpected release filename for " + platform.getKey() + ": " + filename);
            }
            Path original = manifestPath.resolveSibling(filename);
            // This same-build harness has checked the real version above. Exercise downloading as an older client.
            var fixture = new UpdateService.UpdateInfo(version + ".1", original.toUri().toString(), asset.sha256(), asset.notes(), asset.sizeBytes());
            Path downloaded = updater.download(fixture, null);
            try {
                equal(-1L, Files.mismatch(original, downloaded));
                System.out.println(platform.getKey() + ": manifest selection and updater SHA-256 OK");
            } finally {
                Files.delete(downloaded);
            }
        }
    }
    private static void verifyMacUpdater() throws Exception {
        var method=UpdateService.class.getDeclaredMethod("macUpdaterScript");method.setAccessible(true);String script=(String)method.invoke(null);
        for(String required:List.of("ditto -x -k","$candidate/Contents/MacOS/AdisDB",".AdisDB-backup-","/usr/bin/open","/bin/kill -0"))if(!script.contains(required))throw new AssertionError("Missing safe macOS updater step: "+required);
        if(script.contains("sudo")||script.contains("eval "))throw new AssertionError("The macOS updater must not elevate privileges or evaluate paths");
        if (System.getProperty("os.name", "").startsWith("Mac")) verifyMacReplacement(script);
        var windows=UpdateService.class.getDeclaredMethod("updaterScript",String.class);windows.setAccessible(true);String windowsScript=(String)windows.invoke(null,"0.19.00");
        for(String required:List.of("$ExpectedVersion","adisdb-version.txt","$requestedLauncher","AdisDB-update.log","$ElevatedRetry","$newProcess","Invoke-WithRetry","$installedMarker","-WorkingDirectory $temporaryRoot","Set-Location -LiteralPath $temporaryRoot"))if(!windowsScript.contains(required))throw new AssertionError("Missing Windows update verification step: "+required);
    }

    private static void verifyMacReplacement(String script) throws Exception {
        Path root = Files.createTempDirectory("adisdb-mac-update-");
        try {
            var app = Files.createDirectories(root.resolve("Old Install/AdisDB.app/Contents/MacOS")).getParent().getParent();
            Path oldLauncher = app.resolve("Contents/MacOS/AdisDB");
            Files.writeString(oldLauncher, "old launcher");
            var bundle = Files.createDirectories(root.resolve("Build/AdisDB.app/Contents/MacOS")).getParent().getParent();
            var launcher = Files.writeString(bundle.resolve("Contents/MacOS/AdisDB"), "#!/bin/sh\nexit 0\n");
            Files.setPosixFilePermissions(launcher, java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"));
            Files.writeString(bundle.resolve("Contents/Info.plist"), """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <plist version="1.0"><dict>
                    <key>CFBundleShortVersionString</key><string>1.2.3</string>
                    </dict></plist>
                    """);
            for (boolean valid : List.of(false, true)) {
                Path zip = root.resolve("update.zip");
                equal(0, runMacFixture(root, "/usr/bin/ditto", "-c", "-k", "--keepParent", bundle.toString(), zip.toString()));
                Path updater = Files.writeString(root.resolve("apply.sh"), script.replace("/usr/bin/open", "/bin/sh -c 'exit 0' adisdb-test"));
                int status = runMacFixture(root, "/bin/sh", updater.toString(), "2147483647",
                        zip.toString(), app.toString(), updater.toString(), valid ? "1.2.3" : "9.9.9");
                equal(valid ? 0 : 3, status);
                equal(valid ? "#!/bin/sh\nexit 0\n" : "old launcher", Files.readString(oldLauncher));
                equal(false, Files.exists(zip));
                equal(false, Files.exists(updater));
            }
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static int runMacFixture(Path temporary, String... command) throws Exception {
        var builder = new ProcessBuilder(command).inheritIO();
        builder.environment().put("TMPDIR", temporary.toString());
        var process = builder.start();
        if (!process.waitFor(45, java.util.concurrent.TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("macOS updater fixture timed out");
        }
        return process.exitValue();
    }

    private static void verifyMacTransition(Path previous, Path next, String previousVersion) throws Exception {
        if (!System.getProperty("os.name", "").startsWith("Mac")) throw new IllegalStateException("macOS required");
        if (!UpdateService.isNewer(UpdateService.CURRENT_VERSION, previousVersion))
            throw new IllegalArgumentException("The previous package must be an earlier version");
        Path root = Files.createTempDirectory("adisdb-mac-real-update-");
        try {
            Path install = Files.createDirectory(root.resolve("Applications de prueba"));
            Path app = install.resolve("AdisDB.app");
            Path probeLog = root.resolve("versions.txt");
            Path settings = Files.createDirectories(root.resolve("profile/Library/Application Support/NexoDB Studio"))
                    .resolve("settings.properties");
            Files.writeString(settings, "qa-sentinel=preserved\n");
            equal(0, runMacFixture(root, "/usr/bin/ditto", "-x", "-k", previous.toString(), install.toString()));
            var method = UpdateService.class.getDeclaredMethod("macUpdaterScript");
            method.setAccessible(true);
            String script = (String) method.invoke(null);
            for (boolean launchWorks : List.of(false, true)) {
                Path updater = root.resolve("apply.sh");
                Path zip = Files.copy(next, root.resolve("update.zip"));
                // Probe the packaged executable without opening an app against the runner profile.
                String launch = """
                        adisdb_probe() {
                          launcher="$1/Contents/MacOS/AdisDB"
                          version=$("$launcher" --cli version) || return 1
                          printf '%%s\\n' "$version" >> %s
                          if [ %s = false ] && printf '%%s' "$version" | /usr/bin/grep -Fq %s; then return 1; fi
                        }
                        """.formatted(shellArgument(probeLog.toString()), launchWorks, shellArgument(UpdateService.CURRENT_VERSION));
                Files.writeString(updater, script.replace("set -eu", "set -eu\n" + launch)
                        .replace("/usr/bin/open \"$application\"", "adisdb_probe \"$application\""));
                Files.deleteIfExists(probeLog);
                equal(0, runMacFixture(root, app.resolve("Contents/MacOS/AdisDB").toString(), "--cli", "version"));
                equal(launchWorks ? 0 : 6, runMacFixture(root, "/bin/sh", updater.toString(), "2147483647",
                        zip.toString(), app.toString(), updater.toString(), UpdateService.CURRENT_VERSION));
                var versions = Files.readAllLines(probeLog).stream().map(line -> Json.object(line).get("version")).toList();
                equal(launchWorks ? List.of(UpdateService.CURRENT_VERSION)
                        : List.of(UpdateService.CURRENT_VERSION, previousVersion), versions);
                equal("qa-sentinel=preserved\n", Files.readString(settings));
                equal(false, Files.exists(zip));
                equal(false, Files.exists(updater));
                try (var siblings = Files.list(install)) {
                    equal(false, siblings.anyMatch(path -> path.getFileName().toString().startsWith(".AdisDB-backup-")));
                }
            }
            System.out.println(UpdateService.platformKey() + ": full update " + previousVersion + " -> "
                    + UpdateService.CURRENT_VERSION + ", rollback on relaunch failure and profile preservation: OK");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static String shellArgument(String value) {
        return "'" + value.replace("'", "'\"'\"'") + "'";
    }

    private static void verifyWindowsTransition(Path previous, Path next) throws Exception {
        if (!System.getProperty("os.name", "").startsWith("Windows")) throw new IllegalStateException("Windows required");
        Path root = Files.createTempDirectory("adisdb-real-update-");
        try {
            Path installation = Files.createDirectory(root.resolve("instalación anterior"));
            Path stage = Files.createDirectory(root.resolve("working"));
            Path expand = Files.writeString(root.resolve("extract.ps1"),
                    "param($zip,$install)\n$ErrorActionPreference='Stop'\n"
                    + "Add-Type -AssemblyName System.IO.Compression.FileSystem\n"
                    + "[IO.Compression.ZipFile]::ExtractToDirectory($zip, $install)\n");
            runWindowsFixture(stage, "powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", expand.toString(),
                    previous.toString(), installation.toString());
            Path marker = installation.resolve("app/adisdb-version.txt");
            if (Files.readString(marker).trim().equals(UpdateService.CURRENT_VERSION))
                throw new AssertionError("The previous package must contain an earlier version");
            Path zip = Files.copy(next, root.resolve("update.zip"));
            Path updater = root.resolve("apply.ps1");
            var method = UpdateService.class.getDeclaredMethod("updaterScript", String.class);
            method.setAccessible(true);
            String script = (String) method.invoke(null, UpdateService.CURRENT_VERSION);
            String stub = """
                    function Start-Process {
                        param([string]$FilePath, [string]$WorkingDirectory, [switch]$PassThru)
                        [IO.File]::WriteAllText((Join-Path $env:TEMP 'launch.txt'), $FilePath)
                        if ($PassThru) { return [PSCustomObject]@{ HasExited = $false; ExitCode = 0 } }
                    }
                    """;
            Files.writeString(updater, script.replace("$ErrorActionPreference = 'Stop'", stub + "$ErrorActionPreference = 'Stop'"));
            Path launcher = installation.resolve("AdisDB.exe");
            runWindowsFixture(stage, "powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
                    updater.toString(), "2147483647", zip.toString(), installation.toString(), launcher.toString(),
                    UpdateService.CURRENT_VERSION);
            equal(UpdateService.CURRENT_VERSION, Files.readString(marker).trim());
            equal(launcher.toRealPath(), Path.of(Files.readString(stage.resolve("launch.txt"))).toRealPath());
            equal(false, Files.exists(zip));
            equal(false, Files.exists(updater));
            try (var staging = Files.list(stage)) {
                if (staging.anyMatch(path -> Files.isDirectory(path) && path.getFileName().toString().startsWith("AdisDB-")))
                    throw new AssertionError("The updater left its staging directory");
            }
            try (var siblings = Files.list(root)) {
                if (siblings.anyMatch(path -> path.getFileName().toString().startsWith(".AdisDB-backup-")))
                    throw new AssertionError("The updater left its temporary backup");
            }
            System.out.println("Windows package transition to " + UpdateService.CURRENT_VERSION + ": OK");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void runWindowsFixture(Path stage, String... command) throws Exception {
        var builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(stage.resolve("console.txt").toFile());
        builder.environment().put("TEMP", stage.toString());
        builder.environment().put("TMP", stage.toString());
        var process = builder.start();
        if (!process.waitFor(90, java.util.concurrent.TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("Windows updater fixture timed out");
        }
        if (process.exitValue() != 0) {
            var console = new String(Files.readAllBytes(stage.resolve("console.txt")), java.nio.charset.Charset.defaultCharset());
            Path log = stage.resolve("AdisDB-update.log");
            throw new AssertionError(console + (Files.exists(log) ? "\n" + Files.readString(log) : ""));
        }
    }
    private static void verifyRebrandUpdater()throws Exception{
        Path root=Files.createTempDirectory("adisdb-updater-migration-").toAbsolutePath();Path install=Files.createDirectory(root.resolve("installed"));Path temporary=Files.createDirectory(root.resolve("temp"));Path old=install.resolve("NexoDB Studio.exe");Files.writeString(old,"legacy-launcher");
        var method=UpdateService.class.getDeclaredMethod("updaterScript");method.setAccessible(true);String script=(String)method.invoke(null);String stub="function Start-Process { param([string]$FilePath) [IO.File]::WriteAllText($env:ADISDB_TEST_LAUNCH_LOG,$FilePath) }\n";
        // Run real extraction/copy/cleanup, but record launch paths instead of starting any application.
        script=script.replace("$ErrorActionPreference = 'Stop'",stub+"$ErrorActionPreference = 'Stop'");
        for(boolean branded:List.of(true,false)){
            Files.deleteIfExists(install.resolve("AdisDB.exe"));Path archive=root.resolve("update.zip"),log=root.resolve("launch.txt"),file=root.resolve("apply.ps1");
            try(var zip=new java.util.zip.ZipOutputStream(Files.newOutputStream(archive))){zip.putNextEntry(new java.util.zip.ZipEntry(branded?"AdisDB.exe":"NexoDB Studio.exe"));zip.write("new-launcher".getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();zip.putNextEntry(new java.util.zip.ZipEntry("app/nexodb-studio.jar"));zip.write("new-app".getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();}
            Files.writeString(file,script);ProcessBuilder builder=new ProcessBuilder("powershell.exe","-NoProfile","-ExecutionPolicy","Bypass","-File",file.toString(),"2147483647",archive.toString(),install.toString(),old.toString()).redirectErrorStream(true);builder.environment().put("TEMP",temporary.toString());builder.environment().put("TMP",temporary.toString());builder.environment().put("ADISDB_TEST_LAUNCH_LOG",log.toString());Process process=builder.start();if(!process.waitFor(40,java.util.concurrent.TimeUnit.SECONDS)){process.destroyForcibly();throw new AssertionError("Updater migration timed out");}String output=new String(process.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);if(process.exitValue()!=0)throw new AssertionError(output);
            Path expectedLauncher = install.resolve(branded ? "AdisDB.exe" : "NexoDB Studio.exe");
            Path launched = Path.of(Files.readString(log));
            // The runner's TEMP can contain an 8.3 alias. PowerShell expands it before relaunching.
            equal(expectedLauncher.toRealPath(), launched.toRealPath());
            equal("new-app",Files.readString(install.resolve("app/nexodb-studio.jar")));equal(false,Files.exists(archive));equal(false,Files.exists(file));try(var stages=Files.list(temporary)){if(stages.filter(Files::isDirectory).anyMatch(p->p.getFileName().toString().startsWith("AdisDB-")))throw new AssertionError("Updater stage left behind");}
            try(var backups=Files.list(root)){if(backups.anyMatch(p->p.getFileName().toString().startsWith(".AdisDB-backup-")))throw new AssertionError("Updater backup left behind");}
        }
        // Only remove paths created under this verified, isolated temporary fixture.
        try(var paths=Files.walk(root)){for(Path path:paths.sorted(Comparator.reverseOrder()).toList()){if(!path.toAbsolutePath().startsWith(root))throw new AssertionError("Unsafe test cleanup");Files.delete(path);}}
    }

    private static void verifyWindowsRollback() throws Exception {
        Path root = Files.createTempDirectory("adisdb-update-rollback-");
        try {
            Path install = Files.createDirectory(root.resolve("instalación de prueba"));
            Path stage = Files.createDirectory(root.resolve("temporal"));
            Path marker = Files.createDirectories(install.resolve("app")).resolve("adisdb-version.txt");
            Files.writeString(marker, "1.2.3");
            Path launcher = Files.writeString(install.resolve("AdisDB.exe"), "original");
            Path archive = root.resolve("update.zip");
            try (var zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(archive))) {
                zip.putNextEntry(new java.util.zip.ZipEntry("AdisDB.exe"));
                zip.write("candidate".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                zip.closeEntry();
                zip.putNextEntry(new java.util.zip.ZipEntry("app/adisdb-version.txt"));
                zip.write("1.2.4".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            var method = UpdateService.class.getDeclaredMethod("updaterScript", String.class);
            method.setAccessible(true);
            String stub = """
                    function Start-Process {
                        param([string]$FilePath, [string]$WorkingDirectory, [switch]$PassThru)
                        Add-Content -LiteralPath (Join-Path $env:TEMP 'launches.txt') -Value (Get-Content -LiteralPath $FilePath)
                        if ($PassThru) { return [PSCustomObject]@{ HasExited = $true; ExitCode = 23 } }
                    }
                    """;
            String script = (String) method.invoke(null, "1.2.4");
            Path updater = Files.writeString(root.resolve("apply.ps1"),
                    script.replace("$ErrorActionPreference = 'Stop'", stub + "$ErrorActionPreference = 'Stop'"));
            var builder = new ProcessBuilder("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
                    updater.toString(), "2147483647", archive.toString(), install.toString(), launcher.toString(), "1.2.4")
                    .redirectErrorStream(true).redirectOutput(stage.resolve("console.txt").toFile());
            builder.environment().put("TEMP", stage.toString());
            builder.environment().put("TMP", stage.toString());
            var process = builder.start();
            if (!process.waitFor(40, java.util.concurrent.TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new AssertionError("Windows rollback fixture timed out");
            }
            if (process.exitValue() == 0) throw new AssertionError("A failed relaunch was accepted");
            equal(List.of("candidate", "original"), Files.readAllLines(stage.resolve("launches.txt")));
            equal("1.2.3", Files.readString(marker));
            equal("original", Files.readString(launcher));
            try (var staging = Files.list(stage); var siblings = Files.list(root)) {
                if (staging.anyMatch(Files::isDirectory) || siblings.anyMatch(path -> path.getFileName().toString().startsWith(".AdisDB-backup-")))
                    throw new AssertionError("Windows rollback left a staging directory or backup");
            }
            System.out.println("Windows rollback after failed relaunch in a Unicode path: OK");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void verifySignedManifest() throws Exception {
        Path root = Files.createTempDirectory("adisdb-signed-channel-test-");
        try {
            var generator = java.security.KeyPairGenerator.getInstance("Ed25519");
            var keys = generator.generateKeyPair();
            var wrongKey = generator.generateKeyPair();
            Path trust = Files.write(root.resolve("key.der"), keys.getPublic().getEncoded());
            Path manifest = root.resolve("update-manifest.json");
            Path proof = root.resolve("update-manifest.json.proof");
            Path state = root.resolve("state");
            var now = java.time.Instant.parse("2026-12-06T12:00:00Z");
            var clock = java.time.Clock.fixed(now, java.time.ZoneOffset.UTC);
            var service = new UpdateService();
            var assets = new LinkedHashMap<String, Object>();
            for (String platform : List.of("windows-x64", "macos-x64", "macos-arm64", "linux-x64", "linux-arm64")) {
                assets.put(platform, Map.of("downloadUrl", "https://example.com/" + platform + ".zip", "sha256", "a".repeat(64)));
            }
            String json = Json.stringify(Map.of("version", "1.2.3", "platforms", assets));
            for (String platform : assets.keySet()) {
                equal("https://example.com/" + platform + ".zip", UpdateService.parseManifest(json, platform).downloadUrl());
            }
            Files.writeString(manifest, json);
            rejects(() -> service.checkSignedManifest(manifest.toUri(), trust, state, clock));
            rejects(() -> UpdateManifestSigner.writeProof(manifest, manifest.toUri(), 5, now.minusSeconds(60),
                    now.plusSeconds(60), wrongKey.getPrivate(), keys.getPublic(), proof));
            equal(false, Files.exists(proof));
            UpdateManifestSigner.writeProof(manifest, manifest.toUri(), 5, now.minusSeconds(60), now.plusSeconds(60),
                    keys.getPrivate(), keys.getPublic(), proof);
            byte[] original = Files.readAllBytes(proof);
            rejects(() -> UpdateManifestSigner.writeProof(manifest, manifest.toUri(), 6, now.minusSeconds(60),
                    now.plusSeconds(60), keys.getPrivate(), keys.getPublic(), proof));
            equal(true, Arrays.equals(original, Files.readAllBytes(proof)));
            equal("1.2.3", service.checkSignedManifest(manifest.toUri(), trust, state, clock).version());
            equal("1.2.3", new UpdateService().checkSignedManifest(manifest.toUri(), trust, state, clock).version());
            Files.writeString(manifest, json + " ");
            rejects(() -> service.checkSignedManifest(manifest.toUri(), trust, state, clock));
            Files.writeString(manifest, json);
            writeProof(manifest, proof, manifest.toUri(), wrongKey, 6, now.minusSeconds(60), now.plusSeconds(60));
            rejects(() -> service.checkSignedManifest(manifest.toUri(), trust, state, clock));
            writeProof(manifest, proof, root.resolve("other.json").toUri(), keys, 6, now.minusSeconds(60), now.plusSeconds(60));
            rejects(() -> service.checkSignedManifest(manifest.toUri(), trust, state, clock));
            writeProof(manifest, proof, manifest.toUri(), keys, 6, now.minusSeconds(60), now);
            rejects(() -> service.checkSignedManifest(manifest.toUri(), trust, state, clock));
            writeProof(manifest, proof, manifest.toUri(), keys, 6, now.plusSeconds(1), now.plusSeconds(60));
            rejects(() -> service.checkSignedManifest(manifest.toUri(), trust, state, clock));
            writeProof(manifest, proof, manifest.toUri(), keys, 4, now.minusSeconds(60), now.plusSeconds(60));
            rejects(() -> service.checkSignedManifest(manifest.toUri(), trust, state, clock));
            writeProof(manifest, proof, manifest.toUri(), keys, 5, now.minusSeconds(60), now.plusSeconds(61));
            rejects(() -> service.checkSignedManifest(manifest.toUri(), trust, state, clock));
            Files.writeString(manifest, json.replace("1.2.3", "1.2.2"));
            writeProof(manifest, proof, manifest.toUri(), keys, 6, now.minusSeconds(60), now.plusSeconds(60));
            rejects(() -> service.checkSignedManifest(manifest.toUri(), trust, state, clock));
            Files.writeString(manifest, json.replace("1.2.3", "0.1.0"));
            writeProof(manifest, proof, manifest.toUri(), keys, 6, now.minusSeconds(60), now.plusSeconds(60));
            rejects(() -> service.checkSignedManifest(manifest.toUri(), trust, state, clock));
            Files.writeString(manifest, json.replace("1.2.3", "1.2.4"));
            writeProof(manifest, proof, manifest.toUri(), keys, 6, now.minusSeconds(60), now.plusSeconds(60));
            equal("1.2.4", service.checkSignedManifest(manifest.toUri(), trust, state, clock).version());
            System.out.println("Signed update channel: signature, expiry, channel binding, tampering and rollback OK");
        } finally {
            try (var files = Files.walk(root)) {
                for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void rehearseSigning(Path source, Path output) throws Exception {
        var keys = java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Path manifest = Files.copy(source, output.resolve("update-manifest.json"));
        Path proof = output.resolve("update-manifest.json.proof");
        Path publicKey = Files.write(output.resolve("lab-public-spki.der"), keys.getPublic().getEncoded());
        var local = manifest.toUri();
        var now = java.time.Instant.now();
        UpdateManifestSigner.writeProof(manifest, local, 1, now, now.plus(java.time.Duration.ofDays(7)),
                keys.getPrivate(), keys.getPublic(), proof);
        var clock = java.time.Clock.fixed(now.plusSeconds(1), java.time.ZoneOffset.UTC);
        byte[] bytes = Files.readAllBytes(manifest);
        var service = new UpdateService();
        Path state = output.resolve("update-trust");
        String version = service.checkSignedManifest(local, publicKey, state, clock).version();
        Files.writeString(manifest, " ", StandardOpenOption.APPEND);
        try {
            rejects(() -> service.checkSignedManifest(local, publicKey, state, clock));
        } finally {
            Files.write(manifest, bytes);
        }
        equal(version, service.checkSignedManifest(local, publicKey, state, clock).version());
        System.out.println("Laboratorio Ed25519 · " + version + " · manifiesto íntegro aceptado y modificación rechazada");
    }

    private static void writeProof(Path manifest, Path proof, URI channel, java.security.KeyPair keys, long sequence,
                                   java.time.Instant issued, java.time.Instant expires) throws Exception {
        byte[] bytes = Files.readAllBytes(manifest);
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        byte[] payload = Json.stringify(Map.of("format", "adisdb-update-v1", "channel", channel.toASCIIString(),
                "issued", issued.toString(), "expires", expires.toString(), "sequence", sequence,
                "length", bytes.length, "sha256", hash)).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var signature = java.security.Signature.getInstance("Ed25519");
        signature.initSign(keys.getPrivate());
        signature.update(payload);
        var encoder = Base64.getEncoder();
        Files.writeString(proof, Json.stringify(Map.of("payload", encoder.encodeToString(payload),
                "signature", encoder.encodeToString(signature.sign()))));
    }

    private static Set<Path> tempUpdates() throws Exception {
        try (var paths = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return new HashSet<>(paths.filter(p -> p.getFileName().toString().startsWith("nexodb-update-")).toList());
        }
    }
    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
    private interface Action { void run() throws Exception; }
    private static void rejects(Action action) throws Exception {
        try { action.run(); } catch (Exception expected) { return; }
        throw new AssertionError("Invalid update was accepted");
    }
}
