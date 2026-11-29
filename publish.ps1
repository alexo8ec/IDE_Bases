param(
    [string]$DownloadBaseUrl = 'https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist',
    [switch]$SkipTests
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$desktopVersion = (Get-Content -Raw -LiteralPath (Join-Path $root 'VERSION')).Trim()
$androidVersion = (Get-Content -Raw -LiteralPath (Join-Path $root 'android\VERSION')).Trim()

Write-Host "Publicación reproducible de AdisDB $desktopVersion"
Write-Host "Firma pública: desactivada para esta entrega"

if (-not $SkipTests) {
    Write-Host 'Ejecutando pruebas automáticas…'
    & (Join-Path $root 'test.ps1')
    if ($LASTEXITCODE -ne 0) { throw 'Las pruebas automáticas fallaron; no se generará la publicación.' }
} else {
    Write-Warning 'Se omitieron las pruebas automáticas por solicitud explícita.'
}

Write-Host 'Generando paquetes multiplataforma…'
& (Join-Path $root 'release.ps1') -DownloadBaseUrl $DownloadBaseUrl
if ($LASTEXITCODE -ne 0) { throw 'La generación multiplataforma falló.' }

& (Join-Path $root 'tools\promote-latest-release.ps1') -DesktopVersion $desktopVersion -AndroidVersion $androidVersion -DownloadBaseUrl $DownloadBaseUrl
if ($LASTEXITCODE -ne 0) { throw 'No se pudieron promover los paquetes a nombres estables.' }

& (Join-Path $root 'tools\verify-release-artifacts.ps1') -Version $desktopVersion -AndroidVersion $androidVersion
if ($LASTEXITCODE -ne 0) { throw 'La verificación final de artefactos falló.' }
Write-Host 'Publicación completada sin firma pública.'
