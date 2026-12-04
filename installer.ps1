param(
    [string]$DownloadBaseUrl = 'https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist',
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
$jpackageExe = Join-Path $jdkBin 'jpackage.exe'
if (-not (Test-Path -LiteralPath $jpackageExe)) { throw 'El JDK usado para compilar no incluye jpackage.exe.' }
if ($RequireSigning -and -not $CertificateThumbprint) { throw 'La distribucion publica requiere un certificado de firma. Configura NEXODB_SIGN_CERT_THUMBPRINT.' }
$signer = if ($CertificateThumbprint) { Get-NexoSigner $CertificateThumbprint } else { $null }
$version = (Get-Content -Raw -LiteralPath (Join-Path $projectRoot 'VERSION')).Trim()
$wixRoot = Join-Path $projectRoot '.tools\wix314'
$wixArchive = Join-Path $projectRoot '.tools\wix314-binaries.zip'
$wixUrl = 'https://github.com/wixtoolset/wix3/releases/download/wix3141rtm/wix314-binaries.zip'
$wixHash = '6ac824e1642d6f7277d0ed7ea09411a508f6116ba6fae0aa5f2c7daa2ff43d31'
$embeddedManifestUrl = if ($UpdateManifestUrl) {
    $UpdateManifestUrl.Trim()
} elseif ($DownloadBaseUrl) {
    $DownloadBaseUrl.TrimEnd('/') + '/update-manifest.json'
} else { '' }

if (-not (Test-Path (Join-Path $wixRoot 'candle.exe'))) {
    New-Item -ItemType Directory -Path $wixRoot -Force | Out-Null
    Invoke-WebRequest -Uri $wixUrl -OutFile $wixArchive
    $downloadedHash = (Get-FileHash -LiteralPath $wixArchive -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($downloadedHash -ne $wixHash) { throw "El paquete WiX descargado no superó la verificación SHA-256." }
    Expand-Archive -LiteralPath $wixArchive -DestinationPath $wixRoot -Force
}

if (-not $BuildRoot) { $BuildRoot = Join-Path $projectRoot 'build' }
elseif (-not [IO.Path]::IsPathRooted($BuildRoot)) { $BuildRoot = Join-Path $projectRoot $BuildRoot }
if (-not $DistRoot) { $DistRoot = Join-Path $projectRoot 'dist' }
elseif (-not [IO.Path]::IsPathRooted($DistRoot)) { $DistRoot = Join-Path $projectRoot $DistRoot }
$BuildRoot = [IO.Path]::GetFullPath($BuildRoot)
$DistRoot = [IO.Path]::GetFullPath($DistRoot)

& (Join-Path $projectRoot 'package.ps1') -UpdateBaseUrl $DownloadBaseUrl -UpdateManifestUrl $embeddedManifestUrl -CertificateThumbprint $CertificateThumbprint -Channel $Channel -RequireSigning:$RequireSigning -BuildRoot $BuildRoot -DistRoot $DistRoot
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$installerRoot = Join-Path $DistRoot 'installer'
$iconPath = Join-Path $BuildRoot 'adisdb.ico'
New-Item -ItemType Directory -Path $installerRoot -Force | Out-Null
$existingInstaller = Join-Path $installerRoot ("AdisDB-$version.exe")

$previousPath = $env:PATH
$scratch = New-AdisDBBuildScratch installer
try {
    $env:PATH = "$wixRoot;$previousPath"
    & $jpackageExe `
        --type exe `
        --name 'AdisDB' `
        --app-version $version `
        --vendor 'Alex Mite Salazar' `
        --copyright 'Copyright © 2026 Alex Mite Salazar' `
        --description 'Cliente profesional y universal de bases de datos' `
        --app-image (Join-Path $DistRoot "$version/AdisDB") `
        --icon $iconPath `
        --dest $scratch.FullName `
        --install-dir 'AdisDB' `
        --win-per-user-install `
        --win-dir-chooser `
        --win-menu `
        --win-menu-group 'AdisDB' `
        --win-shortcut `
        --win-shortcut-prompt `
        --win-upgrade-uuid '8b7eafbb-43c1-4b70-a75c-fc964e02ea6e'
    if ($LASTEXITCODE -ne 0) { throw 'No se pudo crear el instalador de Windows.' }
    $generatedInstaller = Get-Item -LiteralPath (Join-Path $scratch.FullName "AdisDB-$version.exe")
    if ($signer) { Invoke-NexoSignFile $signer $generatedInstaller.FullName }
    Move-Item -LiteralPath $generatedInstaller.FullName -Destination $existingInstaller -Force
} finally {
    $env:PATH = $previousPath
    Remove-AdisDBBuildScratch $scratch
}

$portable = Join-Path $DistRoot "AdisDB-$version-win64.zip"
$installer = Get-Item -LiteralPath $existingInstaller
$installerHash = (Get-FileHash -LiteralPath $installer.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
$portableHash = (Get-FileHash -LiteralPath $portable -Algorithm SHA256).Hash.ToLowerInvariant()
$launcherPath = Join-Path $DistRoot "$version\AdisDB\AdisDB.exe"
$taskLauncherPath = Join-Path $DistRoot "$version\AdisDB\AdisDB Tasks.exe"
$signing = [ordered]@{
    required = [bool]$RequireSigning
    certificateConfigured = [bool]$signer
    installer = Get-NexoSignatureMetadata $installer.FullName
    launcher = Get-NexoSignatureMetadata $launcherPath
    taskLauncher = if (Test-Path -LiteralPath $taskLauncherPath) { Get-NexoSignatureMetadata $taskLauncherPath } else { $null }
}
if ($RequireSigning -and (-not $signing.installer.signed -or -not $signing.installer.timestamped -or
        -not $signing.launcher.signed -or -not $signing.launcher.timestamped)) {
    throw 'La entrega pública requiere firma Authenticode válida y sello de tiempo en el instalador y el lanzador.'
}
$base = $DownloadBaseUrl.TrimEnd('/')
$release = [ordered]@{
    product = 'AdisDB'
    version = $version
    publisher = 'Alex Mite Salazar'
    contact = 'alexo8ec@hotmail.com'
    installer = [ordered]@{
        file = $installer.Name
        url = if ($base) { "$base/installer/$($installer.Name.Replace(' ', '%20'))" } else { '' }
        sha256 = $installerHash
    }
    portable = [ordered]@{
        file = Split-Path -Leaf $portable
        url = if ($base) { "$base/$(Split-Path -Leaf $portable)" } else { '' }
        sha256 = $portableHash
    }
    signing = $signing
}
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
[System.IO.File]::WriteAllText((Join-Path $DistRoot 'release-manifest.json'),($release | ConvertTo-Json -Depth 4),$utf8NoBom)
@(
    "$installerHash  $($installer.Name)"
    "$portableHash  $(Split-Path -Leaf $portable)"
) | Set-Content -LiteralPath (Join-Path $DistRoot 'SHA256SUMS.txt') -Encoding ascii

Write-Host "Instalador profesional listo: $($installer.FullName)"
Write-Host "Portable: $portable"
Write-Host "Manifiesto para el servidor: $(Join-Path $DistRoot 'release-manifest.json')"
