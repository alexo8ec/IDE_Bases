param(
    [string]$Version = '',
    [string]$AndroidVersion = '',
    [string]$DistRoot = '',
    [ValidateSet('NIGHTLY','BETA','STABLE')][string]$Channel = 'STABLE',
    [switch]$DesktopOnly,
    [switch]$CheckOnly,
    [switch]$RequireWindowsSigning
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
if (-not $Version) { $Version = (Get-Content -Raw -LiteralPath (Join-Path $root 'VERSION')).Trim() }
if (-not $AndroidVersion) { $AndroidVersion = (Get-Content -Raw -LiteralPath (Join-Path $root 'android\VERSION')).Trim() }
$baseDist = if ($DistRoot) { [IO.Path]::GetFullPath($DistRoot) } else { Join-Path $root 'dist' }
$dist = if ($Channel -eq 'STABLE') { $baseDist } else { Join-Path $baseDist ('channels\' + $Channel.ToLowerInvariant()) }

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
$publishedHashes = @{}
if (-not $desktopManifest.platforms) { throw 'El manifiesto debe incluir todos los paquetes de escritorio.' }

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
    if ($name -cne "AdisDB-$suffix") {
        throw "Falta una URL válida para $platform."
    }
    $file = Join-Path $dist $name
    Assert-PackageHash $asset $file
    $files += $file
    $publishedHashes[$name] = $asset.sha256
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
    $publishedHashes['AdisDB-android.apk'] = $androidManifest.sha256
}
$release = Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $dist 'release-manifest.json') | ConvertFrom-Json
$installer = Join-Path $dist 'installer/AdisDB-setup.exe'
if ($release.version -ne $Version -or $release.installer.file -cne 'AdisDB-setup.exe' -or
        $release.installer.url -notmatch '/installer/AdisDB-setup\.exe$') {
    throw 'El manifiesto de publicación no identifica el instalador estable.'
}
Assert-PackageHash ([pscustomobject]@{ sha256 = $release.installer.sha256; downloadUrl = $release.installer.url }) $installer
$files += $installer
$publishedHashes['installer/AdisDB-setup.exe'] = $release.installer.sha256
if ($release.portable.file -cne 'AdisDB-win64.zip' -or $release.portable.url -cne $windows.downloadUrl -or
        $release.portable.sha256 -cne $windows.sha256) {
    throw 'El inventario de publicación discrepa del paquete portable del actualizador.'
}
foreach ($platform in $packages.Keys) {
    $updateAsset = $desktopManifest.platforms.$platform
    $releaseAsset = $release.platforms.$platform
    if ($releaseAsset.downloadUrl -cne $updateAsset.downloadUrl -or $releaseAsset.sha256 -cne $updateAsset.sha256 -or
            $releaseAsset.sizeBytes -ne $updateAsset.sizeBytes) {
        throw "El inventario de publicación discrepa del manifiesto de actualización para $platform."
    }
}
$nativePackages = @(Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $dist 'platform-packages.json') | ConvertFrom-Json)
$seenPlatforms = @{}
foreach ($package in $nativePackages) {
    $platform = [string]$package.platform
    if ($platform -eq 'windows-x64' -or !$packages.Contains($platform) -or $seenPlatforms.ContainsKey($platform) -or
            $package.file -cne "AdisDB-$($packages[$platform])" -or
            $package.sha256 -cne $desktopManifest.platforms.$platform.sha256) {
        throw "Inventario nativo inválido o duplicado para $platform."
    }
    $seenPlatforms[$platform] = $true
}
if ($seenPlatforms.Count -ne ($packages.Count - 1)) { throw 'El inventario nativo está incompleto.' }
$sumIndex = @{}
foreach ($line in (Get-Content -LiteralPath (Join-Path $dist 'SHA256SUMS.txt'))) {
    if ($line -cnotmatch '^([a-f0-9]{64})  ([A-Za-z0-9./_-]+)$' -or $sumIndex.ContainsKey($Matches[2])) {
        throw 'SHA256SUMS.txt contiene una entrada inválida o duplicada.'
    }
    $sumIndex[$Matches[2]] = $Matches[1]
}
foreach ($name in $publishedHashes.Keys) {
    $sidecar = (Get-Content -Raw -LiteralPath (Join-Path $dist "$name.sha256")).Trim()
    $expected = "$($publishedHashes[$name])  $([IO.Path]::GetFileName($name))"
    if ($sidecar -cne $expected -or $sumIndex[$name] -cne $publishedHashes[$name]) {
        throw "Los archivos SHA-256 publicados discrepan para $name."
    }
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
    $jarStream = $jar.Open()
    try { $appJarSha256 = (Get-FileHash -InputStream $jarStream -Algorithm SHA256).Hash.ToLowerInvariant() }
    finally { $jarStream.Dispose() }
    if ($RequireWindowsSigning) {
        . (Join-Path $PSScriptRoot 'CodeSigning.ps1')
        $installSignature = Get-NexoSignatureMetadata -Path $installer
        if (-not $installSignature.timestamped) { throw 'El instalador estable requiere firma Authenticode válida y sello de tiempo.' }
        $launchers = @($entries | Where-Object { $_.FullName -ceq 'AdisDB.exe' })
        if ($launchers.Count -ne 1) { throw 'El ZIP debe contener un único lanzador AdisDB.exe.' }
        $scratch = Join-Path ([IO.Path]::GetTempPath()) ('adisdb-check-authenticode-' + [guid]::NewGuid())
        $launcherPath = Join-Path $scratch 'AdisDB.exe'
        New-Item -ItemType Directory -Path $scratch | Out-Null
        try {
            [IO.Compression.ZipFileExtensions]::ExtractToFile($launchers[0], $launcherPath)
            $launchSignature = Get-NexoSignatureMetadata -Path $launcherPath
            if (-not $launchSignature.timestamped -or $launchSignature.thumbprint -ne $installSignature.thumbprint) {
                throw 'El lanzador del ZIP requiere sello de tiempo y la misma firma válida que el instalador.'
            }
        } finally {
            if (Test-Path -LiteralPath $launcherPath) { Remove-Item -LiteralPath $launcherPath -Force }
            Remove-Item -LiteralPath $scratch
        }
    }
} finally { $archive.Dispose() }
foreach ($file in $files) {
    if (-not (Test-Path -LiteralPath $file -PathType Leaf)) { throw "Falta el artefacto publicado: $file" }
}

if ($CheckOnly) {
    Write-Host "Artefactos verificados: AdisDB $Version ($Channel)."
    return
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
    channel = $Channel
    applicationJarSha256 = $appJarSha256
    verifiedChecks = @('package-sha256', 'update-and-release-manifests', 'native-package-inventory', 'checksum-sidecars', 'windows-embedded-version')
    signaturesRequired = [bool]$RequireWindowsSigning
    artifacts = $checks
}
if (-not $DesktopOnly -and $androidManifest) { $report['androidVersion'] = $AndroidVersion }
$json = $report | ConvertTo-Json -Depth 6
[IO.File]::WriteAllText((Join-Path $dist 'publication-report.json'), $json + "`n", [Text.UTF8Encoding]::new($false))
Write-Host "Artefactos verificados: AdisDB $Version ($Channel)."
Write-Host "Reporte: $(Join-Path $dist 'publication-report.json')"
