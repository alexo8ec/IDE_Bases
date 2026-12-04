param(
    [string]$Version = '',
    [string]$AndroidVersion = '',
    [ValidateSet('NIGHTLY','BETA','STABLE')][string]$Channel = 'STABLE',
    [switch]$DesktopOnly
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
if (-not $Version) { $Version = (Get-Content -Raw -LiteralPath (Join-Path $root 'VERSION')).Trim() }
if (-not $AndroidVersion) { $AndroidVersion = (Get-Content -Raw -LiteralPath (Join-Path $root 'android\VERSION')).Trim() }
$dist = if ($Channel -eq 'STABLE') { Join-Path $root 'dist' } else { Join-Path $root ('dist\channels\' + $Channel.ToLowerInvariant()) }

function Assert-PackageHash($asset, [string]$file) {
    if ($asset.sha256 -notmatch '^[0-9a-f]{64}$') { throw "SHA-256 inválido para $file." }
    if (-not (Test-Path -LiteralPath $file -PathType Leaf)) { throw "Falta el paquete: $file." }
    $uri = [uri]$asset.downloadUrl
    if (-not $uri.IsAbsoluteUri -or $uri.Scheme -ne 'https' -or $uri.UserInfo) { throw "URL HTTPS inválida para $file." }
    $actual = (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash
    if ($actual -ne $asset.sha256) { throw "El SHA-256 no coincide con el manifiesto: $file." }
    if ($asset.PSObject.Properties['sizeBytes'] -and $asset.sizeBytes -ne (Get-Item -LiteralPath $file).Length) {
        throw "El tamaño no coincide con el manifiesto: $file."
    }
}

$desktopManifest = Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $dist 'update-manifest.json') | ConvertFrom-Json
if ($desktopManifest.version -ne $Version) { throw 'La versión del manifiesto de escritorio no coincide con VERSION.' }
if ($desktopManifest.channel -ne $Channel) { throw "El manifiesto no corresponde al canal $Channel." }
$files = @()
if ($desktopManifest.platforms) {
    $packages = [ordered]@{
        'windows-x64' = 'win64.zip'
        'linux-x64' = 'linux-x64.deb'
        'linux-arm64' = 'linux-arm64.deb'
        'macos-x64' = 'macos-x64.zip'
        'macos-arm64' = 'macos-arm64.zip'
    }
    foreach ($platform in $packages.Keys) {
        $asset = $desktopManifest.platforms.$platform
        $suffix = $packages[$platform]
        $name = if ($asset.downloadUrl) { [IO.Path]::GetFileName(([uri]$asset.downloadUrl).AbsolutePath) } else { '' }
        if ($name -notin @("AdisDB-$suffix", "AdisDB-$Version-$suffix")) {
            throw "Falta una URL válida para $platform."
        }
        $file = Join-Path $dist $name
        Assert-PackageHash $asset $file
        $files += $file
    }
    $windows = $desktopManifest.platforms.'windows-x64'
    if ($desktopManifest.downloadUrl -cne $windows.downloadUrl -or $desktopManifest.sha256 -cne $windows.sha256 -or
        $desktopManifest.sizeBytes -ne $windows.sizeBytes) {
        throw 'Los campos de compatibilidad para Windows deben coincidir con windows-x64.'
    }
    if (-not $DesktopOnly) {
        $androidManifest = Get-Content -Raw -LiteralPath (Join-Path $dist 'android-update-manifest.json') | ConvertFrom-Json
        if ($androidManifest.version -ne $AndroidVersion -or $androidManifest.channel -ne $Channel -or $androidManifest.downloadUrl -notmatch '/AdisDB-android\.apk$') {
            throw 'La versión o la URL del manifiesto Android no son válidas.'
        }
        $apk = Join-Path $dist ([IO.Path]::GetFileName($androidManifest.downloadUrl))
        Assert-PackageHash $androidManifest $apk
        $files += $apk
    }
} else {
    # The desktop updater intentionally publishes a versioned portable ZIP. Older
    # verification logic expected the multi-platform publication manifest and
    # incorrectly rejected this valid STABLE artifact.
    if ($desktopManifest.sha256 -notmatch '^[0-9a-f]{64}$' -or $desktopManifest.downloadUrl -notmatch "/AdisDB-$([regex]::Escape($Version))-win64\.zip$") { throw 'El manifiesto actual no contiene una URL y SHA-256 válidos para el paquete de escritorio.' }
    $files += Join-Path $dist "AdisDB-$Version-win64.zip"
    Assert-PackageHash $desktopManifest $files[0]
}
$zip = $files[0]
Add-Type -AssemblyName System.IO.Compression.FileSystem
$archive = [IO.Compression.ZipFile]::OpenRead($zip)
try {
    # Compress-Archive writes backslashes on some versions of PowerShell.
    $entries = @($archive.Entries)
    $marker = $entries | Where-Object { ($_.FullName -replace '\\','/') -eq 'app/adisdb-version.txt' } | Select-Object -First 1
    $jar = $entries | Where-Object { ($_.FullName -replace '\\','/') -eq 'app/nexodb-studio.jar' } | Select-Object -First 1
    if (-not $marker -or -not $jar) { throw 'El ZIP no contiene el marcador de versión y el JAR principal.' }
    $reader = New-Object IO.StreamReader($marker.Open())
    try { if ($reader.ReadToEnd().Trim() -ne $Version) { throw 'El marcador interno del ZIP no coincide con VERSION.' } } finally { $reader.Dispose() }
} finally { $archive.Dispose() }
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
    generatedAtUtc = [DateTimeOffset]::UtcNow.ToString('o')
    reproducibleBuild = $true
    signaturesRequired = $false
    artifacts = $checks
}
if (-not $DesktopOnly -and $androidManifest) { $report['androidVersion'] = $AndroidVersion }
$json = $report | ConvertTo-Json -Depth 6
[IO.File]::WriteAllText((Join-Path $dist 'publication-report.json'), $json + "`n", [Text.UTF8Encoding]::new($false))
Write-Host "Artefactos verificados: AdisDB $Version ($Channel)."
Write-Host "Reporte: $(Join-Path $dist 'publication-report.json')"
