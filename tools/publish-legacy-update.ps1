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
& (Join-Path $PSScriptRoot 'verify-release-artifacts.ps1') -DesktopOnly -CheckOnly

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

$tag = 'adisdb-stable'
$title = "AdisDB $version"
$files = @((Join-Path $dist 'release-manifest.json'), (Join-Path $dist 'SHA256SUMS.txt'),
    (Join-Path $dist 'installer/AdisDB-setup.exe'))
foreach ($platform in $manifest.platforms.PSObject.Properties) {
    $files += Join-Path $dist ([IO.Path]::GetFileName(([uri]$platform.Value.downloadUrl).AbsolutePath))
}
$mobileManifest = Join-Path $dist 'android-update-manifest.json'
if (Test-Path -LiteralPath $mobileManifest -PathType Leaf) {
    $mobile = Get-Content -Raw -Encoding UTF8 -LiteralPath $mobileManifest | ConvertFrom-Json
    $apk = Join-Path $dist 'AdisDB-android.apk'
    if ((Test-Path -LiteralPath $apk -PathType Leaf) -and (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash -eq $mobile.sha256) {
        $files += @($mobileManifest, $apk)
    }
}
$existing = gh release view $tag --repo $Repository --json isDraft,isPrerelease 2>$null
if ($LASTEXITCODE -eq 0) {
    $release = $existing | ConvertFrom-Json
    if ($release.isDraft -or $release.isPrerelease) { throw 'La entrega estable existe con una configuración incompatible.' }
    gh release upload $tag @files --repo $Repository --clobber
    if ($LASTEXITCODE -ne 0) { throw 'GitHub no pudo reemplazar los paquetes estables.' }
    gh release upload $tag $manifestFile --repo $Repository --clobber
    if ($LASTEXITCODE -ne 0) { throw 'GitHub no pudo reemplazar el manifiesto de actualización.' }
    gh release edit $tag --repo $Repository --title $title --notes $manifest.notes --latest
} else {
    $commit = git -C $root rev-parse HEAD
    if ($LASTEXITCODE -ne 0) { throw 'No se pudo resolver el commit de la entrega.' }
    gh release create $tag @files $manifestFile --repo $Repository --target $commit --title $title --notes $manifest.notes --latest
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
