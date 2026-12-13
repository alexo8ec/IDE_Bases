param(
    [Parameter(Mandatory)][string]$DesktopVersion,
    [Parameter(Mandatory)][string]$AndroidVersion,
    [string]$DownloadBaseUrl = 'https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist',
    [string]$DistRoot = '',
    [ValidateSet('NIGHTLY','BETA','STABLE')][string]$Channel = 'STABLE',
    [switch]$DesktopOnly
)

$ErrorActionPreference = 'Stop'

function Write-StableMetadata([string]$Path, [string]$Content) {
    $utf8 = [Text.UTF8Encoding]::new($false)
    for ($attempt = 1; $attempt -le 7; $attempt++) {
        try {
            [IO.File]::WriteAllText($Path, $Content, $utf8)
            return
        } catch {
            $nativeCode = $_.Exception.GetBaseException().HResult -band 0xffff
            if ($attempt -eq 7 -or $nativeCode -notin @(32, 33, 1224)) { throw }
            Start-Sleep -Milliseconds (250 * $attempt)
        }
    }
}

$root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
$stableDist = Join-Path $root 'dist'
$dist = if ($DistRoot) { [IO.Path]::TrimEndingDirectorySeparator([IO.Path]::GetFullPath($DistRoot)) } else { $stableDist }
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

$artifacts = @(
    @{ Source = Join-Path $installerDir "AdisDB-$DesktopVersion.exe"; Stable = Join-Path $publishInstallerDir 'AdisDB-setup.exe' },
    @{ Source = Join-Path $dist "AdisDB-$DesktopVersion-win64.zip"; Stable = Join-Path $publishDist 'AdisDB-win64.zip' },
    @{ Source = Join-Path $dist "AdisDB-$DesktopVersion-linux-x64.deb"; Stable = Join-Path $publishDist 'AdisDB-linux-x64.deb' },
    @{ Source = Join-Path $dist "AdisDB-$DesktopVersion-linux-arm64.deb"; Stable = Join-Path $publishDist 'AdisDB-linux-arm64.deb' },
    @{ Source = Join-Path $dist "AdisDB-$DesktopVersion-macos-x64.zip"; Stable = Join-Path $publishDist 'AdisDB-macos-x64.zip' },
    @{ Source = Join-Path $dist "AdisDB-$DesktopVersion-macos-arm64.zip"; Stable = Join-Path $publishDist 'AdisDB-macos-arm64.zip' }
)
if (-not $DesktopOnly) {
    $artifacts += @{ Source = Join-Path $dist "AdisDB-$AndroidVersion-android.apk"; Stable = Join-Path $publishDist 'AdisDB-android.apk' }
}
$draft = Get-Content -Raw -LiteralPath (Join-Path $dist 'update-manifest.json') | ConvertFrom-Json
$inventory = Get-Content -Raw -LiteralPath (Join-Path $dist 'release-manifest.json') | ConvertFrom-Json
if ($draft.version -ne $DesktopVersion -or $inventory.version -ne $DesktopVersion) {
    throw 'Los manifiestos de origen deben coincidir con la versión de los paquetes.'
}
$expected = @{}
$expected["AdisDB-$DesktopVersion.exe"] = $inventory.installer.sha256
foreach ($asset in $draft.platforms.PSObject.Properties) {
    $expected[[IO.Path]::GetFileName(([uri]$asset.Value.downloadUrl).AbsolutePath)] = $asset.Value.sha256
}
$androidManifest = $null
$androidManifestPath = Join-Path $dist 'android-update-manifest.json'
if (-not $DesktopOnly) {
    $androidManifest = Get-Content -Raw -LiteralPath $androidManifestPath | ConvertFrom-Json
    if ($androidManifest.version -ne $AndroidVersion) { throw 'El manifiesto Android corresponde a otra versión.' }
    $expected["AdisDB-$AndroidVersion-android.apk"] = $androidManifest.sha256
} elseif ($Channel -eq 'STABLE') {
    $androidPackage = Join-Path $publishDist 'AdisDB-android.apk'
    $hasManifest = Test-Path -LiteralPath $androidManifestPath -PathType Leaf
    $hasPackage = Test-Path -LiteralPath $androidPackage -PathType Leaf
    if ($hasManifest -ne $hasPackage -or (-not $hasManifest -and $dist -eq $stableDist)) {
        throw 'El canal estable necesita el APK y su manifiesto Android para conservar la entrega móvil.'
    }
    if ($hasManifest) {
        $androidManifest = Get-Content -Raw -LiteralPath $androidManifestPath | ConvertFrom-Json
        if ($androidManifest.sha256 -notmatch '^[a-f0-9]{64}$' -or
                (Get-FileHash -LiteralPath $androidPackage -Algorithm SHA256).Hash -ne $androidManifest.sha256) {
            throw 'El paquete Android no coincide con el manifiesto.'
        }
    }
}
foreach ($item in $artifacts) {
    $name = [IO.Path]::GetFileName($item.Source)
    $alias = [IO.Path]::GetFileName($item.Stable)
    $hash = if ($expected.ContainsKey($name)) { $expected[$name] } else { $expected[$alias] }
    $candidate = if (Test-Path -LiteralPath $item.Source -PathType Leaf) { $item.Source } else { $item.Stable }
    if (!(Test-Path -LiteralPath $candidate -PathType Leaf) -or $hash -notmatch '^[a-f0-9]{64}$' -or
            (Get-FileHash -LiteralPath $candidate -Algorithm SHA256).Hash -ne $hash) {
        throw "El paquete de origen falta o no coincide con su manifiesto: $name"
    }
}

foreach ($item in $artifacts) {
    if (Test-Path -LiteralPath $item.Source -PathType Leaf) {
        Move-Item -LiteralPath $item.Source -Destination $item.Stable -Force
    }
    $sourceHashFile = "$($item.Source).sha256"
    $stableHashFile = "$($item.Stable).sha256"
    if (Test-Path -LiteralPath $sourceHashFile) { Remove-Item -LiteralPath $sourceHashFile -Force }
    if (Test-Path -LiteralPath $stableHashFile) { Remove-Item -LiteralPath $stableHashFile -Force }
    $hash = (Get-FileHash -LiteralPath $item.Stable -Algorithm SHA256).Hash.ToLowerInvariant()
    "$hash  $([IO.Path]::GetFileName($item.Stable))" | Set-Content -LiteralPath $stableHashFile -Encoding ASCII
}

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
Write-StableMetadata $desktopManifestPath (($desktopManifest | ConvertTo-Json -Depth 8) + "`n")

if (-not $DesktopOnly) {
    $androidManifest | Add-Member -NotePropertyName channel -NotePropertyValue $Channel -Force
    $androidManifest.downloadUrl = "$base/AdisDB-android.apk"
    $androidManifest.sha256 = (Get-FileHash -LiteralPath (Join-Path $publishDist 'AdisDB-android.apk') -Algorithm SHA256).Hash.ToLowerInvariant()
    $androidManifestPath = Join-Path $publishDist 'android-update-manifest.json'
    Write-StableMetadata $androidManifestPath (($androidManifest | ConvertTo-Json -Depth 8) + "`n")
}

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
$releaseManifest | Add-Member -NotePropertyName platforms -NotePropertyValue $desktopManifest.platforms -Force
if ($androidManifest) {
    $releaseManifest | Add-Member -NotePropertyName android -NotePropertyValue $androidManifest -Force
} elseif ($DesktopOnly) {
    $releaseManifest.PSObject.Properties.Remove('android')
}
$releaseManifestPath = Join-Path $publishDist 'release-manifest.json'
Write-StableMetadata $releaseManifestPath (($releaseManifest | ConvertTo-Json -Depth 8) + "`n")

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
    Write-StableMetadata (Join-Path $publishDist 'platform-packages.json') (($platformPackages | ConvertTo-Json -Depth 8) + "`n")
}

$securityManifestPath = Join-Path $dist 'security-manifest.json'
if (Test-Path -LiteralPath $securityManifestPath) {
    $securityManifest = Get-Content -Raw -LiteralPath $securityManifestPath | ConvertFrom-Json
    $securityManifest.windows.installer.file = 'AdisDB-setup.exe'
    Write-StableMetadata (Join-Path $publishDist 'security-manifest.json') (($securityManifest | ConvertTo-Json -Depth 8) + "`n")
}

$sumFiles = @((Join-Path $publishInstallerDir 'AdisDB-setup.exe')) + @(
    (Join-Path $publishDist 'AdisDB-win64.zip'), (Join-Path $publishDist 'AdisDB-linux-x64.deb'),
    (Join-Path $publishDist 'AdisDB-linux-arm64.deb'), (Join-Path $publishDist 'AdisDB-macos-x64.zip'),
    (Join-Path $publishDist 'AdisDB-macos-arm64.zip')
)
if ($androidManifest) {
    $androidPackage = Join-Path $publishDist 'AdisDB-android.apk'
    if ((Get-FileHash -LiteralPath $androidPackage).Hash -ne $androidManifest.sha256) { throw 'El paquete Android no coincide con el manifiesto.' }
    $sumFiles += $androidPackage
}
$lines = foreach ($file in $sumFiles) {
    $relative = [IO.Path]::GetRelativePath($publishDist, $file).Replace('\', '/')
    "$( (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash.ToLowerInvariant() )  $relative"
}
Write-StableMetadata (Join-Path $publishDist 'SHA256SUMS.txt') (($lines -join "`n") + "`n")
Write-Host 'Paquetes promovidos a los nombres fijos del canal.'
