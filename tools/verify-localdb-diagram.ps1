[CmdletBinding(DefaultParameterSetName = "test")]
param(
    [Parameter(ParameterSetName = "test", Mandatory)][string]$JdbcDriver,
    [Parameter(ParameterSetName = "test")][string]$Jar = 'build/nexodb-studio.jar',
    [Parameter(ParameterSetName = "test")][string]$Libraries = 'build/lib',
    [Parameter(ParameterSetName = "test")][switch]$Dark,
    [Parameter(ParameterSetName = "test")][ValidateSet('Diagram','Routine','DevOps','Toolbar','Columns','Checkpoint','MigrationGrants','Monitor','Backup','Promotion','Paging','Structure')][string]$Scenario = 'Diagram',
    [Parameter(ParameterSetName = "test")][string]$H2Driver = 'build/h2-test.jar',
    [Parameter(ParameterSetName = "test")][ValidateSet('1','1.25','1.5','2')][string]$Scale = '1',
    [Parameter(ParameterSetName = "test")][string]$ReportRoot = 'build/qa-sqlserver-diagram',
    [Parameter(ParameterSetName = "relay", Mandatory)][string]$Pipe,
    [Parameter(ParameterSetName = "relay", Mandatory)][string]$Ready
)

$ErrorActionPreference = 'Stop'
if ($PSCmdlet.ParameterSetName -eq 'relay') {
if ($Pipe -notmatch '^LOCALDB#[0-9A-F]+\\tsql\\query$') { throw 'Solo se admite la tubería de la instancia LocalDB temporal.' }
Add-Type -TypeDefinition @'
using System;
using System.IO;
using System.IO.Pipes;
using System.Net;
using System.Net.Sockets;
using System.Threading.Tasks;

public static class LocalDbRelay
{
    public static async Task Run(string name, string ready)
    {
        var listener = new TcpListener(IPAddress.Loopback, 0);
        listener.Start();
        try
        {
            File.WriteAllText(ready, ((IPEndPoint)listener.LocalEndpoint).Port.ToString());
            while (true)
            {
                var client = await listener.AcceptTcpClientAsync();
                _ = Forward(client, name);
            }
        }
        finally { listener.Stop(); }
    }

    private static async Task Forward(TcpClient client, string name)
    {
        using (client)
        using (var pipe = new NamedPipeClientStream(".", name, PipeDirection.InOut, PipeOptions.Asynchronous))
        {
            try
            {
                await pipe.ConnectAsync(7000);
                var network = client.GetStream();
                await await Task.WhenAny(network.CopyToAsync(pipe), pipe.CopyToAsync(network));
            }
            catch (IOException) { }
            catch (TimeoutException error) { Console.Error.WriteLine(error.Message); }
        }
    }
}
'@
[LocalDbRelay]::Run($Pipe,$Ready).GetAwaiter().GetResult()
    exit 0
}

$repo = Split-Path $PSScriptRoot
$jdk = Split-Path (Get-Command javac).Source
$driver = (Resolve-Path -LiteralPath $JdbcDriver).Path
$authDirectory = Split-Path $driver
$jarPath = (Resolve-Path -LiteralPath $Jar).Path
$libsPath = (Resolve-Path -LiteralPath $Libraries).Path
$instance = 'AdisDBDiagram' + [Guid]::NewGuid().ToString('N').Substring(0,12)
$token = [Guid]::NewGuid().ToString('N')
$fixture = (New-Item -ItemType Directory -Path (Join-Path $ReportRoot $instance) -Force).FullName
$readyFile = Join-Path $fixture 'relay.port'
$relayProcess = $null
$created = $false
$route = "(localdb)\$instance"
$testCp = "$fixture/classes;$jarPath;$libsPath/*"
$testName = switch ($Scenario) {
    'Routine' { 'NativeSqlServerRoutineSignatureTest' }
    'DevOps' { 'NativeSqlServerDevOpsScopeTest' }
    'Toolbar' { 'QueryEngineToolbarWindowTest' }
    'Columns' { 'NativeSqlServerColumnCatalogTest' }
    'Checkpoint' { 'NativeCheckpointLoadTest' }
    'MigrationGrants' { 'NativeSqlServerScheduledGrantsTest' }
    'Monitor' { 'ServerActivityTest' }
    'Backup' { 'NativePortableBackupTasksTest' }
    'Promotion' { 'NativeSqlServerMigrationTest' }
    'Paging' { 'NativeQueryStreamingTest' }
    'Structure' { 'MigrationSandboxServiceTest' }
    default { 'NativeSqlServerDiagramCatalogTest' }
}
$sources = @((Join-Path $repo "tests/com/nexodb/db/$testName.java"))
if ($Scenario -eq 'Structure') {
    $testCp += ";$driver"
    $sources += (Join-Path $repo 'tests/com/nexodb/MetadataFixture.java')
}
if ($Scenario -eq 'Routine') { $sources += (Join-Path $repo 'tests/com/nexodb/ui/NativeRoutineSignatureWindowTest.java') }
if ($Scenario -eq 'Toolbar') {
    $sources = @((Join-Path $repo 'tests/com/nexodb/ui/QueryEngineToolbarWindowTest.java'),
        (Join-Path $repo 'tests/com/nexodb/db/ComparisonAndSymbolsTest.java'))
}
if ($Scenario -eq 'Checkpoint') {
    $sources += @((Join-Path $repo 'tests/com/nexodb/db/SandboxProvidersTest.java'),
        (Join-Path $repo 'tests/com/nexodb/db/NativePostgresDiagramForeignKeysTest.java'))
}
& "$jdk/javac.exe" --release 17 -encoding UTF-8 -cp $testCp -d "$fixture/classes" @sources
if ($LASTEXITCODE) { throw 'No se pudo compilar la prueba de SQL Server.' }

function Invoke-FixtureSql([string]$Database, [string]$Sql) {
    & sqlcmd -S $route -E -C -b -d $Database -l 10 -Q $Sql
    if ($LASTEXITCODE) { throw "Falló el SQL de prueba en $Database." }
}

try {
    & SqlLocalDB create $instance
    if ($LASTEXITCODE) { throw 'No se pudo crear la instancia temporal.' }
    $created = $true
    & SqlLocalDB start $instance
    if ($LASTEXITCODE) { throw 'No se pudo iniciar la instancia temporal.' }
    $details = (& SqlLocalDB info $instance | Out-String)
    if ($details -notmatch '(?i)np:\\\\\.\\pipe\\(LOCALDB#[0-9a-f]+\\tsql\\query)') { throw 'No se encontró la tubería de la instancia temporal.' }
    $pipeName = $Matches[1]

    $sqlPath = $fixture.Replace("'", "''")
    Invoke-FixtureSql 'master' "CREATE TABLE dbo.adisdb_checkpoint_marker(token VARCHAR(32) NOT NULL); INSERT INTO dbo.adisdb_checkpoint_marker VALUES('$token');"
    if ($Scenario -notin @('Checkpoint','Monitor')) {
        Invoke-FixtureSql 'master' "CREATE DATABASE adisdb_diagram ON (NAME='diagram',FILENAME='$sqlPath\diagram.mdf') LOG ON (NAME='diagram_log',FILENAME='$sqlPath\diagram.ldf');"
        Invoke-FixtureSql 'adisdb_diagram' "EXEC('CREATE SCHEMA sales'); EXEC('CREATE SCHEMA archive');"
    }
    if ($Scenario -eq 'Backup') {
        Invoke-FixtureSql 'master' "CREATE DATABASE adisdb_restore ON (NAME='restore',FILENAME='$sqlPath\restore.mdf') LOG ON (NAME='restore_log',FILENAME='$sqlPath\restore.ldf');"
    }
    if ($Scenario -in @('Promotion','MigrationGrants')) {
        Invoke-FixtureSql 'master' "CREATE DATABASE adisdb_approval ON (NAME='approval',FILENAME='$sqlPath\approval.mdf') LOG ON (NAME='approval_log',FILENAME='$sqlPath\approval.ldf');"
    }

    $pwsh = (Get-Process -Id $PID).Path
    $arguments = @('-NoProfile', '-File', ('"' + $PSCommandPath + '"'), '-Pipe', $pipeName, '-Ready', ('"' + $readyFile + '"'))
    $relayProcess = Start-Process -FilePath $pwsh -ArgumentList $arguments -WindowStyle Hidden -PassThru -RedirectStandardOutput "$fixture/relay.log" -RedirectStandardError "$fixture/relay-error.log"
    for ($attempt = 0; $attempt -lt 100 -and !(Test-Path -LiteralPath $readyFile); $attempt++) {
        if ($relayProcess.HasExited) { throw 'Falló el puente de la instancia temporal.' }
        Start-Sleep -Milliseconds 100
    }
    if (!(Test-Path -LiteralPath $readyFile)) { throw 'El puente de la instancia temporal no respondió.' }
    $port = (Get-Content -Raw -LiteralPath $readyFile).Trim()
    $entry = if ($Scenario -eq 'Toolbar') { "com.nexodb.ui.$testName" } else { "com.nexodb.db.$testName" }
    $testArgs = if ($Scenario -eq 'Toolbar') { @('sqlserver', $port, $token, $driver, $fixture) } else { @($port, $token, $driver) }
    if ($Scenario -eq 'Checkpoint') { $testArgs += (Join-Path $fixture 'checkpoint-journal') }
    if ($Scenario -eq 'MigrationGrants') { $testArgs += $fixture }
    if ($Scenario -eq 'Routine') { $testArgs += $fixture }
    if ($Scenario -eq 'Monitor') { $testArgs = @('--localdb', $port, $token, $driver) }
    if ($Scenario -eq 'Backup') { $testArgs = @('sqlserver', $port, $token, $driver, $fixture, (Resolve-Path -LiteralPath $H2Driver).Path) }
    if ($Scenario -eq 'Promotion') { $testArgs += $fixture }
    if ($Scenario -eq 'Structure') { $testArgs = @('--structure-localdb', $port, $token) }
    $testJvm = @('-Djava.awt.headless=false')
    if ($Scenario -eq 'Paging') {
        $testArgs += @('sqlserver', $fixture)
        $testJvm = @('-Djava.awt.headless=true', '-Xmx96m')
    }
    & "$jdk/java.exe" "-Djava.library.path=$authDirectory" @testJvm '-Dfile.encoding=UTF-8' '-Dnexodb.disableDraftPersistence=true' "-Dnexodb.settingsFile=$fixture/settings.properties" "-Dadisdb.test.darkDiagram=$($Dark.IsPresent.ToString().ToLowerInvariant())" "-Dflatlaf.uiScale=$Scale" -cp $testCp $entry @testArgs
    if ($LASTEXITCODE) { throw 'Falló la prueba de SQL Server.' }
} finally {
    if ($relayProcess -and !$relayProcess.HasExited) { Stop-Process -Id $relayProcess.Id }
    if ($created) {
        if ($Scenario -eq 'Backup') {
            & sqlcmd -S $route -E -C -b -d master -l 5 -Q 'DROP DATABASE IF EXISTS adisdb_restore;'
        }
        if ($Scenario -in @('Promotion','MigrationGrants')) {
            & sqlcmd -S $route -E -C -b -d master -l 5 -Q 'DROP DATABASE IF EXISTS adisdb_approval;'
        }
        if ($Scenario -ne 'Monitor') {
            $fixtureDatabase = if ($Scenario -eq 'Checkpoint') { 'adisdb_checkpoint_load' } else { 'adisdb_diagram' }
            & sqlcmd -S $route -E -C -b -d master -l 5 -Q "DROP DATABASE IF EXISTS [$fixtureDatabase];"
        }
        & SqlLocalDB stop $instance -i
        & SqlLocalDB delete $instance
    }
}
