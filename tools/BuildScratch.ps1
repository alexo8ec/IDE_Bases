function New-AdisDBBuildScratch([ValidateSet('package','runtime','installer')][string]$Purpose) {
    $tempRoot = (Resolve-Path -LiteralPath ([IO.Path]::GetTempPath())).ProviderPath
    $name = 'adisdb-' + $Purpose + '-' + [Guid]::NewGuid().ToString('N')
    New-Item -ItemType Directory -Path (Join-Path $tempRoot $name) -ErrorAction Stop
}

function Remove-AdisDBBuildScratch([IO.DirectoryInfo]$Directory) {
    $tempRoot = (Resolve-Path -LiteralPath ([IO.Path]::GetTempPath())).ProviderPath
    $item = Get-Item -LiteralPath $Directory.FullName -Force -ErrorAction SilentlyContinue
    if (-not $item) { return }
    $actual = (Resolve-Path -LiteralPath $item.FullName).ProviderPath
    if (-not $item.PSIsContainer -or $item.LinkType -or $actual -ne $Directory.FullName -or
            [IO.Path]::GetDirectoryName($actual) -ne $tempRoot.TrimEnd([IO.Path]::DirectorySeparatorChar) -or
            $item.Name -notmatch '^adisdb-(package|runtime|installer)-[A-Za-z0-9]+$') {
        throw "Ruta temporal de compilación inesperada: $actual"
    }
    Remove-Item -LiteralPath $actual -Recurse -Force -ErrorAction Stop
}
