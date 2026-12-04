param(
    [Parameter(Mandatory)][string]$DesktopVersion,
    [Parameter(Mandatory)][string]$AndroidVersion,
    [string]$DownloadBaseUrl = 'https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist',
    [ValidateSet('NIGHTLY','BETA','STABLE')][string]$Channel = 'STABLE'
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
$dist = Join-Path $root 'dist'
$publishDist = if ($Channel -eq 'STABLE') { $dist } else {
    $channelDir = Join-Path $dist ('channels\' + $Channel.ToLowerInvariant())
    New-Item -ItemType Directory -Path $channelDir -Force | Out-Null
    $channelDir
}
$installerDir = Join-Path $dist 'installer'
$publishInstallerDir = if ($Channel -eq 'STABLE') { $installerDir } else {
    $channelInstallerDir = Join-Path $publishDist 'installer'
    New-Item -ItemType Directory -Path $channelInstallerDir -Force | Out-Null
    $channelInstallerDir
}

$distPath = (Resolve-Path -LiteralPath $dist).Path.TrimEnd([IO.Path]::DirectorySeparatorChar)
$oldImages = @(Get-ChildItem -LiteralPath $distPath -Directory |
    Where-Object { $_.Name -match '^\d+\.\d+\.\d+$' })
foreach ($image in $oldImages) {
    $expected = Join-Path $distPath $image.Name
    if ((Resolve-Path -LiteralPath $image.FullName).Path -ne $expected -or $image.LinkTarget) {
        throw "Ruta inesperada al limpiar la imagen de AdisDB: $($image.FullName)"
    }
}

$artifacts = @(
    @{ Source = Join-Path $installerDir "AdisDB-$DesktopVersion.exe"; Stable = Join-Path $publishInstallerDir 'AdisDB-setup.exe' },
    @{ Source = Join-Path $dist "AdisDB-$DesktopVersion-win64.zip"; Stable = Join-Path $publishDist 'AdisDB-win64.zip' },
    @{ Source = Join-Path $dist "AdisDB-$DesktopVersion-linux-x64.deb"; Stable = Join-Path $publishDist 'AdisDB-linux-x64.deb' },
    @{ Source = Join-Path $dist "AdisDB-$DesktopVersion-linux-arm64.deb"; Stable = Join-Path $publishDist 'AdisDB-linux-arm64.deb' },
    @{ Source = Join-Path $dist "AdisDB-$DesktopVersion-macos-x64.zip"; Stable = Join-Path $publishDist 'AdisDB-macos-x64.zip' },
    @{ Source = Join-Path $dist "AdisDB-$DesktopVersion-macos-arm64.zip"; Stable = Join-Path $publishDist 'AdisDB-macos-arm64.zip' },
    @{ Source = Join-Path $dist "AdisDB-$AndroidVersion-android.apk"; Stable = Join-Path $publishDist 'AdisDB-android.apk' }
)

foreach ($item in $artifacts) {
    if (Test-Path -LiteralPath $item.Source -PathType Leaf) {
        if (Test-Path -LiteralPath $item.Stable) { Remove-Item -LiteralPath $item.Stable -Force }
        Move-Item -LiteralPath $item.Source -Destination $item.Stable -Force
    } elseif (-not (Test-Path -LiteralPath $item.Stable -PathType Leaf)) {
        throw "Falta el paquete antes de promoverlo: $($item.Source)"
    }
    $sourceHashFile = "$($item.Source).sha256"
    $stableHashFile = "$($item.Stable).sha256"
    if (Test-Path -LiteralPath $sourceHashFile) { Remove-Item -LiteralPath $sourceHashFile -Force }
    if (Test-Path -LiteralPath $stableHashFile) { Remove-Item -LiteralPath $stableHashFile -Force }
    $hash = (Get-FileHash -LiteralPath $item.Stable -Algorithm SHA256).Hash.ToLowerInvariant()
    "$hash  $([IO.Path]::GetFileName($item.Stable))" | Set-Content -LiteralPath $stableHashFile -Encoding ASCII
}

# El paquete Android anterior también conserva un hash separado; se sustituye por el alias único.
$oldAndroidHash = Join-Path $dist "AdisDB-$AndroidVersion-android.apk.sha256"
if (Test-Path -LiteralPath $oldAndroidHash) { Remove-Item -LiteralPath $oldAndroidHash -Force }

# Elimina solamente artefactos versionados de AdisDB; no toca manifiestos ni archivos ajenos.
Get-ChildItem -LiteralPath $dist -File -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -match '^AdisDB-\d+\.\d+\.\d+-(win64|linux-x64|linux-arm64|macos-x64|macos-arm64|android)\.' } |
    Remove-Item -Force
Get-ChildItem -LiteralPath $installerDir -File -Filter 'AdisDB-*.exe' -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -ne 'AdisDB-setup.exe' } | Remove-Item -Force
foreach ($image in $oldImages) { Remove-Item -LiteralPath $image.FullName -Recurse -Force }

$base = $DownloadBaseUrl.TrimEnd('/')
$desktopManifestPath = Join-Path $dist 'update-manifest.json'
$desktopManifest = Get-Content -Raw -LiteralPath $desktopManifestPath | ConvertFrom-Json
$stableNames = @{
    'windows-x64' = 'AdisDB-win64.zip'; 'linux-x64' = 'AdisDB-linux-x64.deb';
    'linux-arm64' = 'AdisDB-linux-arm64.deb'; 'macos-x64' = 'AdisDB-macos-x64.zip';
    'macos-arm64' = 'AdisDB-macos-arm64.zip'
}
foreach ($platform in $stableNames.Keys) {
    $asset = $desktopManifest.platforms.$platform
    $stablePath = Join-Path $publishDist $stableNames[$platform]
    $asset.downloadUrl = "$base/$($stableNames[$platform])"
    $asset.sha256 = (Get-FileHash -LiteralPath $stablePath -Algorithm SHA256).Hash.ToLowerInvariant()
    $asset | Add-Member -NotePropertyName sizeBytes -NotePropertyValue (Get-Item -LiteralPath $stablePath).Length -Force
}
$desktopManifest.channel = $Channel
$desktopManifest.downloadUrl = "$base/$($stableNames['windows-x64'])"
$desktopManifest.sha256 = $desktopManifest.platforms.'windows-x64'.sha256
$desktopManifest | Add-Member -NotePropertyName sizeBytes -NotePropertyValue $desktopManifest.platforms.'windows-x64'.sizeBytes -Force
$desktopManifestPath = Join-Path $publishDist 'update-manifest.json'
[IO.File]::WriteAllText($desktopManifestPath, ($desktopManifest | ConvertTo-Json -Depth 8) + "`n", [Text.UTF8Encoding]::new($false))

$androidManifestPath = Join-Path $dist 'android-update-manifest.json'
$androidManifest = Get-Content -Raw -LiteralPath $androidManifestPath | ConvertFrom-Json
$androidManifest | Add-Member -NotePropertyName channel -NotePropertyValue $Channel -Force
$androidManifest.downloadUrl = "$base/AdisDB-android.apk"
$androidManifest.sha256 = (Get-FileHash -LiteralPath (Join-Path $publishDist 'AdisDB-android.apk') -Algorithm SHA256).Hash.ToLowerInvariant()
$androidManifestPath = Join-Path $publishDist 'android-update-manifest.json'
[IO.File]::WriteAllText($androidManifestPath, ($androidManifest | ConvertTo-Json -Depth 8) + "`n", [Text.UTF8Encoding]::new($false))

$releaseManifestPath = Join-Path $dist 'release-manifest.json'
$releaseManifest = Get-Content -Raw -LiteralPath $releaseManifestPath | ConvertFrom-Json
$releaseManifest.installer.file = 'AdisDB-setup.exe'
$releaseManifest.installer.url = "$base/installer/AdisDB-setup.exe"
$releaseManifest.installer.sha256 = (Get-FileHash -LiteralPath (Join-Path $publishInstallerDir 'AdisDB-setup.exe') -Algorithm SHA256).Hash.ToLowerInvariant()
if ($releaseManifest.signing -and $releaseManifest.signing.installer) {
    $releaseManifest.signing.installer.file = 'AdisDB-setup.exe'
}
$releaseManifest.portable.file = 'AdisDB-win64.zip'
$releaseManifest.portable.url = "$base/AdisDB-win64.zip"
$releaseManifest.portable.sha256 = (Get-FileHash -LiteralPath (Join-Path $publishDist 'AdisDB-win64.zip') -Algorithm SHA256).Hash.ToLowerInvariant()
$releaseManifest.platforms = $desktopManifest.platforms
if ($releaseManifest.android) { $releaseManifest.android = $androidManifest }
$releaseManifestPath = Join-Path $publishDist 'release-manifest.json'
[IO.File]::WriteAllText($releaseManifestPath, ($releaseManifest | ConvertTo-Json -Depth 8) + "`n", [Text.UTF8Encoding]::new($false))

# Los manifiestos auxiliares también deben apuntar al único alias estable.
$platformPackagesPath = Join-Path $dist 'platform-packages.json'
if (Test-Path -LiteralPath $platformPackagesPath) {
    $stableByPlatform = @{
        'linux-x64' = 'AdisDB-linux-x64.deb'; 'linux-arm64' = 'AdisDB-linux-arm64.deb'
        'macos-x64' = 'AdisDB-macos-x64.zip'; 'macos-arm64' = 'AdisDB-macos-arm64.zip'
    }
    $platformPackages = Get-Content -Raw -LiteralPath $platformPackagesPath | ConvertFrom-Json
    foreach ($package in $platformPackages) {
        if ($stableByPlatform.ContainsKey([string]$package.platform)) {
            $stableName = $stableByPlatform[[string]$package.platform]
            $package.file = $stableName
            $package.sha256 = (Get-FileHash -LiteralPath (Join-Path $publishDist $stableName) -Algorithm SHA256).Hash.ToLowerInvariant()
        }
    }
    [IO.File]::WriteAllText($platformPackagesPath, ($platformPackages | ConvertTo-Json -Depth 8) + "`n", [Text.UTF8Encoding]::new($false))
}

$securityManifestPath = Join-Path $dist 'security-manifest.json'
if (Test-Path -LiteralPath $securityManifestPath) {
    $securityManifest = Get-Content -Raw -LiteralPath $securityManifestPath | ConvertFrom-Json
    $securityManifest.windows.installer.file = 'AdisDB-setup.exe'
    [IO.File]::WriteAllText($securityManifestPath, ($securityManifest | ConvertTo-Json -Depth 8) + "`n", [Text.UTF8Encoding]::new($false))
}

$sumFiles = @((Join-Path $publishInstallerDir 'AdisDB-setup.exe')) + @(
    (Join-Path $publishDist 'AdisDB-win64.zip'), (Join-Path $publishDist 'AdisDB-linux-x64.deb'),
    (Join-Path $publishDist 'AdisDB-linux-arm64.deb'), (Join-Path $publishDist 'AdisDB-macos-x64.zip'),
    (Join-Path $publishDist 'AdisDB-macos-arm64.zip'), (Join-Path $publishDist 'AdisDB-android.apk')
)
$lines = foreach ($file in $sumFiles) {
    $relative = [IO.Path]::GetRelativePath($publishDist, $file).Replace('\', '/')
    "$( (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash.ToLowerInvariant() )  $relative"
}
[IO.File]::WriteAllText((Join-Path $dist 'SHA256SUMS.txt'), (($lines -join "`n") + "`n"), [Text.UTF8Encoding]::new($false))
Write-Host 'Paquetes promovidos a nombres estables; se conservará solamente una copia por plataforma.'
