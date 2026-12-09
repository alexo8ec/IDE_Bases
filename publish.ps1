param(
    [string]$DownloadBaseUrl = 'https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist',
    [ValidateSet('NIGHTLY','BETA','STABLE')][string]$Channel = 'STABLE',
    [switch]$SkipTests,
    [switch]$DesktopOnly,
    [switch]$RequireWindowsSigning
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$desktopVersion = (Get-Content -Raw -LiteralPath (Join-Path $root 'VERSION')).Trim()
$androidVersion = (Get-Content -Raw -LiteralPath (Join-Path $root 'android\VERSION')).Trim()

Write-Host "Publicación reproducible de AdisDB $desktopVersion"
Write-Host "Canal de publicación: $Channel"
if ($RequireWindowsSigning) {
    . (Join-Path $root 'tools/CodeSigning.ps1')
    $null = Get-NexoSigner -Thumbprint $env:NEXODB_SIGN_CERT_THUMBPRINT
}

if (-not $SkipTests) {
    Write-Host 'Ejecutando pruebas automáticas…'
    & (Join-Path $root 'test.ps1')
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas automáticas fallaron; no se generará la publicación.' }
} else {
    Write-Warning 'Se omitieron las pruebas automáticas por solicitud explícita.'
}

Write-Host 'Generando paquetes multiplataforma…'
$channelBaseUrl = if ($Channel -eq 'STABLE') { $DownloadBaseUrl } else {
    $normalizedBase = $DownloadBaseUrl.TrimEnd('/')
    $channelSuffix = '/channels/' + $Channel.ToLowerInvariant()
    if ($normalizedBase.EndsWith($channelSuffix, [StringComparison]::OrdinalIgnoreCase)) {
        $normalizedBase
    } else {
        $normalizedBase + $channelSuffix
    }
}
& (Join-Path $root 'release.ps1') -DownloadBaseUrl $channelBaseUrl -Channel $Channel -DesktopOnly:$DesktopOnly -RequireWindowsSigning:$RequireWindowsSigning
if ($LASTEXITCODE -ne 0) { throw 'La generación multiplataforma falló.' }

& (Join-Path $root 'tools\promote-latest-release.ps1') -DesktopVersion $desktopVersion -AndroidVersion $androidVersion -DownloadBaseUrl $channelBaseUrl -Channel $Channel -DesktopOnly:$DesktopOnly
if ($LASTEXITCODE -ne 0) { throw 'No se pudieron promover los paquetes a nombres estables.' }

& (Join-Path $root 'tools\verify-release-artifacts.ps1') -Version $desktopVersion -AndroidVersion $androidVersion -Channel $Channel -DesktopOnly:$DesktopOnly -RequireWindowsSigning:$RequireWindowsSigning
if ($LASTEXITCODE -ne 0) { throw 'La verificación final de artefactos falló.' }
& (Join-Path $root 'tools\clean-old-desktop-builds.ps1') -DistRoot (Join-Path $root 'dist')
Write-Host 'Paquetes de publicación preparados.'
