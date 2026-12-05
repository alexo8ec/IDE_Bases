param(
    [Parameter(Mandatory)][string]$Source,
    [Parameter(Mandatory)][string]$Destination,
    [switch]$IncludeAndroid
)

$ErrorActionPreference = 'Stop'
$packages = @(
    'AdisDB-win64.zip', 'AdisDB-linux-x64.deb', 'AdisDB-linux-arm64.deb',
    'AdisDB-macos-x64.zip', 'AdisDB-macos-arm64.zip', 'installer/AdisDB-setup.exe'
)
$manifests = @(
    'update-manifest.json', 'release-manifest.json', 'platform-packages.json',
    'security-manifest.json', 'publication-report.json', 'SHA256SUMS.txt'
)
if ($IncludeAndroid) {
    $packages += 'AdisDB-android.apk'
    $manifests += 'android-update-manifest.json'
}

$files = $packages + $manifests
$files += @($packages | ForEach-Object { "$_.sha256" })
foreach ($file in $files) {
    if (-not (Test-Path -LiteralPath (Join-Path $Source $file) -PathType Leaf)) {
        throw "Incompleto el candidato de publicación. Falta $file."
    }
}
New-Item -ItemType Directory -Path (Join-Path $Destination 'installer') -Force | Out-Null
foreach ($file in $files) {
    Copy-Item -LiteralPath (Join-Path $Source $file) -Destination (Join-Path $Destination $file) -Force
}
