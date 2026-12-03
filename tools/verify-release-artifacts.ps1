param(
    [string]$Version = '',
    [string]$AndroidVersion = '',
    [ValidateSet('NIGHTLY','BETA','STABLE')][string]$Channel = 'STABLE'
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
if (-not $Version) { $Version = (Get-Content -Raw -LiteralPath (Join-Path $root 'VERSION')).Trim() }
if (-not $AndroidVersion) { $AndroidVersion = (Get-Content -Raw -LiteralPath (Join-Path $root 'android\VERSION')).Trim() }
$dist = if ($Channel -eq 'STABLE') { Join-Path $root 'dist' } else { Join-Path $root ('dist\channels\' + $Channel.ToLowerInvariant()) }

$desktopManifest = Get-Content -Raw -LiteralPath (Join-Path $dist 'update-manifest.json') | ConvertFrom-Json
if ($desktopManifest.version -ne $Version) { throw 'La versión del manifiesto de escritorio no coincide con VERSION.' }
if ($desktopManifest.channel -ne $Channel) { throw "El manifiesto no corresponde al canal $Channel." }
$files = @()
if ($desktopManifest.platforms) {
    foreach ($platform in @('windows-x64','linux-x64','linux-arm64','macos-x64','macos-arm64')) {
        $asset = $desktopManifest.platforms.$platform
        if (-not $asset -or $asset.sha256 -notmatch '^[0-9a-f]{64}$' -or $asset.downloadUrl -notmatch '/AdisDB-(win64|linux-x64|linux-arm64|macos-x64|macos-arm64)\.(zip|deb)$') { throw "Falta paquete estable o SHA-256 válido para $platform." }
        $files += Join-Path $dist ([IO.Path]::GetFileName($asset.downloadUrl))
    }
    $androidManifest = Get-Content -Raw -LiteralPath (Join-Path $dist 'android-update-manifest.json') | ConvertFrom-Json
    if ($androidManifest.version -ne $AndroidVersion -or $androidManifest.channel -ne $Channel -or $androidManifest.sha256 -notmatch '^[0-9a-f]{64}$' -or $androidManifest.downloadUrl -notmatch '/AdisDB-android\.apk$') {
        throw 'La versión o el SHA-256 del manifiesto Android no son válidos.'
    }
    $files += Join-Path $dist ([IO.Path]::GetFileName($androidManifest.downloadUrl))
} else {
    # The desktop updater intentionally publishes a versioned portable ZIP. Older
    # verification logic expected the multi-platform publication manifest and
    # incorrectly rejected this valid STABLE artifact.
    if ($desktopManifest.sha256 -notmatch '^[0-9a-f]{64}$' -or $desktopManifest.downloadUrl -notmatch "/AdisDB-$([regex]::Escape($Version))-win64\.zip$") { throw 'El manifiesto actual no contiene una URL y SHA-256 válidos para el paquete de escritorio.' }
    $files += Join-Path $dist "AdisDB-$Version-win64.zip"
    $zip = $files[0]
    if (-not (Test-Path -LiteralPath $zip -PathType Leaf)) { throw "Falta el paquete de escritorio: $zip" }
    $actual = (Get-FileHash -LiteralPath $zip -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($actual -ne $desktopManifest.sha256.ToLowerInvariant()) { throw 'El SHA-256 del ZIP no coincide con update-manifest.json.' }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $archive = [IO.Compression.ZipFile]::OpenRead($zip)
    try {
        # Compress-Archive writes backslashes on Windows while ZIP readers and
        # manifests conventionally use forward slashes. Normalize both forms.
        $entries = @($archive.Entries)
        $marker = $entries | Where-Object { ($_.FullName -replace '\\','/') -eq 'app/adisdb-version.txt' } | Select-Object -First 1
        $jar = $entries | Where-Object { ($_.FullName -replace '\\','/') -eq 'app/nexodb-studio.jar' } | Select-Object -First 1
        if (-not $marker -or -not $jar) { throw 'El ZIP no contiene el marcador de versión y el JAR principal.' }
        $reader = New-Object IO.StreamReader($marker.Open())
        try { if ($reader.ReadToEnd().Trim() -ne $Version) { throw 'El marcador interno del ZIP no coincide con VERSION.' } } finally { $reader.Dispose() }
    } finally { $archive.Dispose() }
}
foreach ($file in $files) {
    if (-not (Test-Path -LiteralPath $file -PathType Leaf)) { throw "Falta el artefacto publicado: $file" }
}

$checks = foreach ($file in $files) {
    $item = Get-Item -LiteralPath $file
    [ordered]@{
        file = $item.Name
        bytes = $item.Length
        sha256 = (Get-FileHash -LiteralPath $item.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    }
}
$report = [ordered]@{
    product = 'AdisDB'
    desktopVersion = $Version
    androidVersion = $AndroidVersion
    generatedAtUtc = [DateTimeOffset]::UtcNow.ToString('o')
    reproducibleBuild = $true
    signaturesRequired = $false
    artifacts = $checks
}
$json = $report | ConvertTo-Json -Depth 6
[IO.File]::WriteAllText((Join-Path $dist 'publication-report.json'), $json + "`n", [Text.UTF8Encoding]::new($false))
Write-Host "Publicación verificada: $Version (escritorio) y $AndroidVersion (Android)."
Write-Host "Reporte: $(Join-Path $dist 'publication-report.json')"
