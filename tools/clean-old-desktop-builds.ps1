[CmdletBinding(SupportsShouldProcess)]
param([Parameter(Mandatory)][string]$DistRoot)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath $DistRoot).Path
$rootItem = Get-Item -LiteralPath $root -Force
if (-not $rootItem.PSIsContainer -or $rootItem.Name -ne 'dist' -or ($rootItem.LinkType)) {
    throw 'La limpieza requiere un directorio dist real.'
}
$version = '[0-9]+\.[0-9]+\.[0-9]+'
$artifact = '^AdisDB-' + $version + '-(?:win64\.zip|linux-(?:x64|arm64)\.deb|macos-(?:x64|arm64)\.zip|android\.apk|universal\.zip|setup\.exe)(?:\.sha256)?$'
$legacyInstaller = '^AdisDB-' + $version + '\.exe(?:\.sha256)?$'
$knownMetadata = @('update-manifest.json', 'release-manifest.json', 'platform-packages.json', 'SHA256SUMS.txt')

function Remove-GeneratedFile($item, [string]$parent) {
    $expected = Join-Path $parent $item.Name
    $actual = (Resolve-Path -LiteralPath $item.FullName).Path
    if ($actual -ne $expected -or ($item.LinkType)) {
        throw "Ruta insegura para la limpieza: $($item.FullName)"
    }
    if ($PSCmdlet.ShouldProcess($actual, 'Retirar compilación antigua')) {
        Remove-Item -LiteralPath $actual -Force
    }
}

foreach ($item in (Get-ChildItem -LiteralPath $root -File -Force)) {
    if ($item.Name -match $artifact) { Remove-GeneratedFile $item $root }
}
$installer = Join-Path $root 'installer'
if (Test-Path -LiteralPath $installer -PathType Container) {
    $info = Get-Item -LiteralPath $installer -Force
    if ((Resolve-Path -LiteralPath $installer).Path -ne $installer -or ($info.LinkType)) {
        throw 'Ruta de instaladores inesperada.'
    }
    foreach ($item in (Get-ChildItem -LiteralPath $installer -File -Force)) {
        if ($item.Name -match $legacyInstaller) { Remove-GeneratedFile $item $installer }
    }
}
foreach ($image in (Get-ChildItem -LiteralPath $root -Directory -Force)) {
    if ($image.Name -notmatch "^$version$") { continue }
    $actual = (Resolve-Path -LiteralPath $image.FullName).Path
    if ($actual -ne (Join-Path $root $image.Name) -or ($image.LinkType)) {
        throw "Ruta de compilación inesperada: $($image.FullName)"
    }
    $manifest = Join-Path $actual 'update-manifest.json'
    $marker = Join-Path $actual 'AdisDB/app/adisdb-version.txt'
    $recognized = $false
    if (Test-Path -LiteralPath $manifest -PathType Leaf) {
        $recognized = (Get-Content -LiteralPath $manifest -Raw | ConvertFrom-Json).version -eq $image.Name
    }
    if (!$recognized -and (Test-Path -LiteralPath $marker -PathType Leaf)) {
        $recognized = (Get-Content -LiteralPath $marker -Raw).Trim() -eq $image.Name
    }
    if (!$recognized) { continue }
    $items = Get-ChildItem -LiteralPath $actual -Force
    $unknown = $items | Where-Object {
        ($_.PSIsContainer -and $_.Name -ne 'AdisDB') -or
        (!$_.PSIsContainer -and $_.Name -notmatch $artifact -and $_.Name -notin $knownMetadata)
    }
    if ($unknown) { continue }
    $reparse = Get-ChildItem -LiteralPath $actual -Recurse -Force | Where-Object {
        $_.LinkType
    } | Select-Object -First 1
    if ($reparse) { continue }
    if ($PSCmdlet.ShouldProcess($actual, 'Retirar compilación antigua')) {
        Remove-Item -LiteralPath $actual -Recurse -Force
    }
}
