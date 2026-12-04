param(
    [string]$UpdateBaseUrl = 'https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist',
    [string]$UpdateManifestUrl = '',
    [string]$CertificateThumbprint = $env:NEXODB_SIGN_CERT_THUMBPRINT,
    [ValidateSet('NIGHTLY','BETA','STABLE')][string]$Channel = 'STABLE',
    [switch]$RequireSigning,
    [string]$BuildRoot = '',
    [string]$DistRoot = ''
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
. (Join-Path $projectRoot 'tools/CodeSigning.ps1')
. (Join-Path $projectRoot 'tools/BuildScratch.ps1')
$javacCommand = Get-Command javac -ErrorAction Stop
$jdkBin = Split-Path -Parent $javacCommand.Source
$javaExe = Join-Path $jdkBin 'java.exe'
$jpackageExe = Join-Path $jdkBin 'jpackage.exe'
if (-not (Test-Path -LiteralPath $javaExe) -or -not (Test-Path -LiteralPath $jpackageExe)) {
    throw 'El JDK usado para compilar no incluye java.exe y jpackage.exe.'
}
if ($RequireSigning -and -not $CertificateThumbprint) { throw 'La distribucion publica requiere un certificado de firma. Configura NEXODB_SIGN_CERT_THUMBPRINT.' }
$signer = if ($CertificateThumbprint) { Get-NexoSigner $CertificateThumbprint } else { $null }
$version = (Get-Content -Raw -LiteralPath (Join-Path $projectRoot 'VERSION')).Trim()
if (-not $BuildRoot) { $BuildRoot = Join-Path $projectRoot 'build' }
elseif (-not [IO.Path]::IsPathRooted($BuildRoot)) { $BuildRoot = Join-Path $projectRoot $BuildRoot }
$BuildRoot = [IO.Path]::GetFullPath($BuildRoot)
& (Join-Path $projectRoot 'build.ps1') -BuildRoot $BuildRoot
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

if (-not $DistRoot) { $DistRoot = Join-Path $projectRoot 'dist' }
elseif (-not [IO.Path]::IsPathRooted($DistRoot)) { $DistRoot = Join-Path $projectRoot $DistRoot }
$distRoot = [IO.Path]::GetFullPath($DistRoot)
$releaseRoot = Join-Path $distRoot $version
$appRoot = Join-Path $releaseRoot 'AdisDB'
$embeddedManifestUrl = if ($UpdateManifestUrl) {
    $UpdateManifestUrl.Trim()
} elseif ($UpdateBaseUrl) {
    $UpdateBaseUrl.TrimEnd('/') + '/update-manifest.json'
} else { '' }
$iconPath = Join-Path $BuildRoot 'adisdb.ico'
& $javaExe -cp (Join-Path $BuildRoot 'classes') com.nexodb.tools.IconBuilder `
    (Join-Path $projectRoot 'resources\com\nexodb\assets\adisdb-icon.png') `
    $iconPath
if ($LASTEXITCODE -ne 0) { throw 'No se pudo generar el icono de Windows.' }
New-Item -ItemType Directory -Path $releaseRoot -Force | Out-Null
if ((Get-Item -LiteralPath $distRoot -Force).LinkType -or (Get-Item -LiteralPath $releaseRoot -Force).LinkType) {
    throw 'La ruta de distribución redirige a otro directorio.'
}
$scratch = New-AdisDBBuildScratch package
try {
    $productionInput = Join-Path $scratch.FullName 'input'
    $imageOutput = Join-Path $scratch.FullName 'image'
    $taskLauncherProperties = Join-Path $scratch.FullName 'task-runner.properties'
    New-Item -ItemType Directory -Path $productionInput | Out-Null
    Copy-Item -LiteralPath (Join-Path $BuildRoot 'nexodb-studio.jar') -Destination $productionInput
    Copy-Item -LiteralPath (Join-Path $BuildRoot 'lib') -Destination $productionInput -Recurse
    Copy-Item -LiteralPath (Join-Path $BuildRoot 'drivers') -Destination $productionInput -Recurse
    @(
        'main-jar=nexodb-studio.jar'
        'main-class=com.nexodb.tools.TaskRunnerMain'
        'win-console=false'
        'java-options=-Dfile.encoding=UTF-8'
    ) | Set-Content -LiteralPath $taskLauncherProperties -Encoding ascii
    & $jpackageExe `
        --type app-image `
        --name 'AdisDB' `
        --app-version $version `
        --vendor 'AdisOne' `
        --description 'Cliente universal de bases de datos' `
        --input $productionInput `
        --main-jar 'nexodb-studio.jar' `
        --main-class 'com.nexodb.App' `
        --add-launcher "AdisDB Tasks=$taskLauncherProperties" `
        --icon $iconPath `
        --dest $imageOutput `
        --add-modules 'java.desktop,java.sql,java.prefs,java.naming,java.net.http,java.security.jgss,jdk.security.auth,jdk.crypto.ec' `
        --java-options '-Dfile.encoding=UTF-8' `
        --java-options '-Djava.net.useSystemProxies=true' `
        --java-options '-Dsun.java2d.d3d=false' `
        --java-options '-Dsun.java2d.opengl=false' `
        --java-options '-Dsun.security.jgss.native=true' `
        --java-options "-Dnexodb.updateManifest=$embeddedManifestUrl" `
        --java-options '-Xms16m' `
        --java-options '-Xmx256m' `
        --java-options '-XX:+UseSerialGC'

    if ($LASTEXITCODE -ne 0) { throw 'No se pudo crear la aplicacion portable.' }
    $sourceApp = Join-Path $imageOutput 'AdisDB'
    $copied = $false
    $copyError = $null
    for ($attempt = 1; $attempt -le 8 -and -not $copied; $attempt++) {
        try {
            if (Test-Path -LiteralPath $appRoot) {
                $existing = Get-Item -LiteralPath $appRoot -Force
                if ($existing.LinkType -or (Resolve-Path -LiteralPath $appRoot).ProviderPath -ne $appRoot) {
                    throw 'La ruta de la imagen de salida no es válida.'
                }
                Remove-Item -LiteralPath $appRoot -Recurse -Force
            }
            Copy-Item -LiteralPath $sourceApp -Destination $appRoot -Recurse -Force
            if (-not (Test-Path -LiteralPath (Join-Path $appRoot 'AdisDB.exe'))) {
                throw 'El ejecutable no apareció en la copia de salida.'
            }
            $copied = $true
        } catch {
            $copyError = $_
            Start-Sleep -Milliseconds 750
        }
    }
    if (-not $copied) { throw "Windows mantuvo bloqueado el ejecutable generado: $copyError" }
} finally {
    Remove-AdisDBBuildScratch $scratch
}
# Marker used by the in-place updater to verify that the extracted package is the requested version.
Set-Content -LiteralPath (Join-Path $appRoot 'app\adisdb-version.txt') -Value $version -Encoding ascii
foreach ($legacyName in @('AdisDB-0.1.0-win64.zip', 'AdisDB-0.2.0-win64.zip', 'AdisDB-0.3.0-win64.zip', 'AdisDB-0.3.1-win64.zip')) {
    $legacyZipPath = Join-Path $distRoot $legacyName
    if (Test-Path $legacyZipPath) { Remove-Item -LiteralPath $legacyZipPath -Force }
}
$mainLauncher = Join-Path $appRoot 'AdisDB.exe'
if ($signer) {
    Invoke-NexoSignFile $signer $mainLauncher
    $taskLauncher = Join-Path $appRoot 'AdisDB Tasks.exe'
    if (Test-Path -LiteralPath $taskLauncher) { Invoke-NexoSignFile $signer $taskLauncher }
}
$zipPath = Join-Path $distRoot ("AdisDB-$version-win64.zip")
if (Test-Path $zipPath) { Remove-Item -LiteralPath $zipPath -Force }
Compress-Archive -Path (Join-Path $appRoot '*') -DestinationPath $zipPath -CompressionLevel Optimal
# Older NexoDB updaters restart the original executable after copying this ZIP.
# Ship compatible launcher/config aliases in the update ZIP; the installed product is AdisDB.
Add-Type -AssemblyName System.IO.Compression.FileSystem
$archive = [IO.Compression.ZipFile]::Open($zipPath,[IO.Compression.ZipArchiveMode]::Update)
try {
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive,(Join-Path $appRoot 'AdisDB.exe'),'NexoDB Studio.exe') | Out-Null
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive,(Join-Path $appRoot 'app/AdisDB.cfg'),'app/NexoDB Studio.cfg') | Out-Null
} finally { $archive.Dispose() }
$zipHash = (Get-FileHash -LiteralPath $zipPath -Algorithm SHA256).Hash.ToLowerInvariant()
$downloadUrl = if ($UpdateBaseUrl) { $UpdateBaseUrl.TrimEnd('/') + '/' + $zipPath.Split([IO.Path]::DirectorySeparatorChar)[-1] } else { '' }
$notes = "AdisDB ${version}: actualización disponible. Consulta el historial de cambios para ver las novedades verificadas."
$changelogPath = Join-Path $projectRoot 'CHANGELOG.md'
if (Test-Path -LiteralPath $changelogPath) {
    $changelog = Get-Content -Raw -Encoding UTF8 -LiteralPath $changelogPath
    $versionPattern = [regex]::Escape($version)
    $ellipsis = [char]0x2026
    $entry = [regex]::Match($changelog, "(?ms)^##[ \t]+$versionPattern(?:[ \t]+[^\r\n]*)?\r?\n(?<body>.*?)(?=^##[ \t]|\z)")
    if ($entry.Success) {
        $bullets = [regex]::Matches($entry.Groups['body'].Value, '(?m)^\s*-\s+(.+?)\s*$') |
            ForEach-Object { $_.Groups[1].Value.Trim() } |
            Where-Object { $_ -ne '' }
        if ($bullets.Count -gt 0) {
            $summary = ($bullets | Select-Object -First 4) -join ' '
            $summary = $summary -replace '\*\*', '' -replace '`', ''
            if ($summary.Length -gt 720) { $summary = $summary.Substring(0, 717).TrimEnd() + $ellipsis }
            $notes = "AdisDB ${version}: $summary"
        }
    }
}
$manifest = [ordered]@{
    version = $version
    channel = $Channel
    downloadUrl = $downloadUrl
    sha256 = $zipHash
    sizeBytes = (Get-Item -LiteralPath $zipPath).Length
    notes = $notes
}
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
[System.IO.File]::WriteAllText((Join-Path $distRoot 'update-manifest.json'),($manifest | ConvertTo-Json),$utf8NoBom)
Write-Host "Aplicacion portable lista: $appRoot\AdisDB.exe"
Write-Host "Paquete para distribuir: $zipPath"
Write-Host "Manifiesto de actualizacion: $distRoot\update-manifest.json"

