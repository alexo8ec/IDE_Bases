param([Parameter(Mandatory)][string]$Repository)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$dist = Join-Path $root 'dist'
$version = (Get-Content -Raw -LiteralPath (Join-Path $root 'VERSION')).Trim()
$manifestFile = Join-Path $dist 'update-manifest.json'
$manifestText = (Get-Content -Encoding UTF8 -Raw -LiteralPath $manifestFile).Replace("`r`n", "`n").Trim()
$manifest = $manifestText | ConvertFrom-Json
if ($manifest.channel -ne 'STABLE' -or $manifest.version -ne $version) {
    throw 'El enlace histórico debe servir la entrega estable actual.'
}
& (Join-Path $PSScriptRoot 'verify-release-artifacts.ps1') -DesktopOnly

function Read-PublicManifest([string]$Url) {
    $response = Invoke-WebRequest -Uri $Url -TimeoutSec 25
    $content = $response.Content
    if ($content -is [byte[]]) { $content = [Text.Encoding]::UTF8.GetString($content) }
    return ([string]$content).Replace("`r`n", "`n").Trim()
}

$currentUrl = "https://raw.githubusercontent.com/$Repository/refs/heads/main/dist/update-manifest.json"
$current = Read-PublicManifest ($currentUrl + '?version=' + $version)
if ($current -cne $manifestText) {
    throw 'El manifiesto de main todavía no coincide con la entrega verificada.'
}

$tag = "v$version"
$legacySpecific = "https://github.com/$Repository/releases/download/$tag/update-manifest.json"
$existing = gh release view $tag --repo $Repository --json url,isDraft,isPrerelease 2>$null
if ($LASTEXITCODE -eq 0) {
    $release = $existing | ConvertFrom-Json
    if ($release.isDraft -or $release.isPrerelease -or (Read-PublicManifest $legacySpecific) -cne $manifestText) {
        throw "La entrega $tag ya existe y su manifiesto no coincide. Revísala antes de promoverla."
    }
    gh release edit $tag --repo $Repository --latest
} else {
    $files = @($manifestFile, (Join-Path $dist 'release-manifest.json'), (Join-Path $dist 'SHA256SUMS.txt'))
    foreach ($platform in $manifest.platforms.PSObject.Properties) {
        $files += Join-Path $dist ([IO.Path]::GetFileName(([uri]$platform.Value.downloadUrl).AbsolutePath))
    }
    $inventory = Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $dist 'release-manifest.json') | ConvertFrom-Json
    $installer = Join-Path (Join-Path $dist 'installer') $inventory.installer.file
    if ((Get-FileHash -LiteralPath $installer -Algorithm SHA256).Hash -ne $inventory.installer.sha256) {
        throw 'El instalador no coincide con el manifiesto de la entrega.'
    }
    $files += $installer
    $mobileManifest = Join-Path $dist 'android-update-manifest.json'
    if (Test-Path -LiteralPath $mobileManifest -PathType Leaf) {
        $mobile = Get-Content -Raw -Encoding UTF8 -LiteralPath $mobileManifest | ConvertFrom-Json
        $apk = Join-Path $dist ([IO.Path]::GetFileName(([uri]$mobile.downloadUrl).AbsolutePath))
        if ((Test-Path -LiteralPath $apk -PathType Leaf) -and (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash -eq $mobile.sha256) {
            $files += @($mobileManifest, $apk)
        }
    }
    $commit = git -C $root rev-parse HEAD
    if ($LASTEXITCODE -ne 0) { throw 'No se pudo resolver el commit de la entrega.' }
    gh release create $tag @files --repo $Repository --target $commit --title "AdisDB $version" --notes $manifest.notes --latest
}
if ($LASTEXITCODE -ne 0) { throw 'GitHub no pudo publicar la entrega estable.' }

$legacyUrl = "https://github.com/$Repository/releases/latest/download/update-manifest.json"
for ($attempt = 0; $attempt -lt 5; $attempt++) {
    try {
        if ((Read-PublicManifest ($legacyUrl + '?version=' + $version)) -ceq $manifestText) {
            Write-Host "Los canales actual e histórico devuelven el mismo manifiesto de AdisDB $version."
            return
        }
    } catch {
        if ($attempt -eq 4) { throw }
    }
    if ($attempt -lt 4) { Start-Sleep -Seconds 3 }
}
throw 'El enlace histórico no devuelve todavía el manifiesto estable publicado.'
