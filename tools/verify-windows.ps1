param([string]$ManifestUrl = '', [string]$DistRoot = '')
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'BuildScratch.ps1')
if (-not $DistRoot) { $DistRoot = Join-Path $root 'dist' }
elseif (-not [IO.Path]::IsPathRooted($DistRoot)) { $DistRoot = Join-Path $root $DistRoot }
$DistRoot = [IO.Path]::GetFullPath($DistRoot)
$version = (Get-Content -LiteralPath (Join-Path $root 'VERSION') -Raw).Trim()
$image = Join-Path $DistRoot "$version/AdisDB"
$scratch = New-AdisDBBuildScratch runtime
try {
    $verification = $scratch.FullName
    $jdk = Split-Path -Parent (Split-Path -Parent (Get-Command javac.exe).Source)
    $runtime = Join-Path $verification 'runtime'
    Copy-Item -LiteralPath (Join-Path $image 'runtime') -Destination $runtime -Recurse
    # jpackage omits the java command. Add the matching JDK command only to this
    # disposable test copy; all modules and JVM libraries are the shipped runtime.
    Copy-Item -LiteralPath (Join-Path $jdk 'bin\java.exe') -Destination (Join-Path $runtime 'bin\java.exe')
    $modules = Get-Content -LiteralPath (Join-Path $runtime 'release') -Raw
    if ($modules -notmatch 'jdk.crypto.ec') { throw 'Packaged runtime is missing jdk.crypto.ec' }
    & javac -encoding UTF-8 -d $verification (Join-Path $PSScriptRoot 'RuntimeTlsCheck.java')
    if ($LASTEXITCODE -ne 0) { throw 'Cannot compile runtime verification' }
    $testArgs = @('-cp', $verification, 'RuntimeTlsCheck')
    if ($ManifestUrl) { $testArgs += $ManifestUrl }
    & (Join-Path $runtime 'bin\java.exe') @testArgs
    if ($LASTEXITCODE -ne 0) { throw 'Packaged runtime TLS verification failed' }
    $exe = Join-Path $DistRoot "installer/AdisDB-$version.exe"
    if ((Get-Item -LiteralPath $exe).VersionInfo.FileVersion -ne $version) { throw 'Incorrect installer version' }
    $runner = Join-Path $image 'AdisDB Tasks.exe'
    if (-not (Test-Path -LiteralPath $runner)) { throw 'Packaged external task runner is missing' }
    Write-Host "Windows $version installer and runtime verified."
} finally {
    Remove-AdisDBBuildScratch $scratch
}
