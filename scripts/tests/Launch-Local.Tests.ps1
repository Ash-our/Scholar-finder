#Requires -Version 7.0
$ErrorActionPreference = 'Stop'
$fixturePath = Join-Path ([IO.Path]::GetTempPath()) ('scholar-launcher-test-' + [guid]::NewGuid().ToString('N'))
$fixtureRuntime = Join-Path $fixturePath '.runtime'
$fixtureScripts = Join-Path $fixturePath 'scripts'
$fixture = @{ ForeignPort = $true; Services = $false; Site = $false; Setup = 0; Records = 0; ImportAttempts = 0 }

function Get-NetTCPConnection([string]$State) {
    if ($fixture.ForeignPort) {
        [pscustomobject]@{ LocalPort = 27017; LocalAddress = '127.0.0.1'; OwningProcess = 40020 }
        return
    }
    if ($fixture.Services) {
        [pscustomobject]@{ LocalPort = 27017; LocalAddress = '127.0.0.1'; OwningProcess = 40021 }
        [pscustomobject]@{ LocalPort = 9092; LocalAddress = '127.0.0.1'; OwningProcess = 40022 }
        [pscustomobject]@{ LocalPort = 9093; LocalAddress = '127.0.0.1'; OwningProcess = 40022 }
    }
    if ($fixture.Site) {
        [pscustomobject]@{ LocalPort = 8000; LocalAddress = '127.0.0.1'; OwningProcess = 40023 }
    }
}

function Get-CimInstance([string]$ClassName, [string]$Filter) {
    $process = @{
        'ProcessId=40021' = @('mongodb-test\bin\mongod.exe', 'mongo-data')
        'ProcessId=40022' = @('jdk-test\bin\java.exe', 'kafka.properties')
        'ProcessId=40023' = @('jdk-test\bin\java.exe', 'scala-api.args')
    }[$Filter]
    [pscustomobject]@{
        ExecutablePath = Join-Path $fixtureRuntime $process[0]
        CommandLine = Join-Path $fixtureRuntime $process[1]
    }
}

function Invoke-RestMethod([string]$Uri, [switch]$NoProxy, [int]$TimeoutSec) {
    if ($Uri -ne 'http://127.0.0.1:8000/api/health' -or -not $NoProxy) { throw 'Health check must stay on loopback.' }
    @{ application = 'scholarship-map'; implementation = 'Scala'; database = 'scholarshipmap_launcher' }
}

function Start-Process { throw 'The smoke test must never open a browser.' }

try {
    New-Item -ItemType Directory -Path $fixtureScripts -Force | Out-Null
    $launcher = Join-Path $fixtureScripts 'Launch-Local.ps1'
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot '..\Launch-Local.ps1') -Destination $launcher
    @'
$fixture.Setup++
New-Item -ItemType Directory -Path (Join-Path $fixturePath 'target'), (Join-Path $fixturePath 'frontend\dist') -Force | Out-Null
Set-Content -LiteralPath (Join-Path $fixturePath 'target\runtime-classpath.txt') -Value 'fixture'
Set-Content -LiteralPath (Join-Path $fixturePath 'frontend\dist\index.html') -Value 'fixture'
Set-Content -LiteralPath (Join-Path $fixtureRuntime 'java-home.txt') -Value 'fixture'
'@ | Set-Content -LiteralPath (Join-Path $fixtureScripts 'Setup-Project.ps1')
    @'
$fixture.Services = $true
'{"mongo":40021,"kafka":40022}' | Set-Content -LiteralPath (Join-Path $fixtureRuntime 'services.json')
'@ | Set-Content -LiteralPath (Join-Path $fixtureScripts 'Start-LocalServices.ps1')
    @'
if ($env:SM_MONGO_URI -ne 'mongodb://127.0.0.1:27017' -or $env:SM_MONGO_DATABASE -ne 'scholarshipmap_launcher' -or $env:SM_KAFKA_BOOTSTRAP -ne '127.0.0.1:9092') {
    throw 'Launcher storage and Kafka settings were not isolated.'
}
switch ($args[0]) {
    stats { @{ catalogue_records = $fixture.Records } | ConvertTo-Json }
    'import-snapshot' {
        $fixture.Records = 1
        $fixture.ImportAttempts++
        if ($fixture.ImportAttempts -eq 1) { throw 'Example interrupted import.' }
    }
    default { throw "Unexpected launcher command: $($args[0])" }
}
'@ | Set-Content -LiteralPath (Join-Path $fixtureScripts 'Invoke-Scala.ps1')
    @'
$fixture.Site = $true
'{"api":40023}' | Set-Content -LiteralPath (Join-Path $fixtureRuntime 'app-processes.json')
'@ | Set-Content -LiteralPath (Join-Path $fixtureScripts 'Start-Project.ps1')

    try {
        & $launcher -NoBrowser
        throw 'An unrelated MongoDB listener was accepted.'
    } catch {
        if ($_.Exception.Message -notlike 'Port 27017 is already in use*') { throw }
    }
    if ($fixture.Setup -ne 0) { throw 'The launcher ran setup despite a port conflict.' }

    $fixture.ForeignPort = $false
    try {
        & $launcher -NoBrowser
        throw 'The site started despite an interrupted snapshot import.'
    } catch {
        if ($_.Exception.Message -ne 'Example interrupted import.') { throw }
    }
    if ($fixture.Site) { throw 'The site started with only part of its initial catalogue.' }
    & $launcher -NoBrowser
    & $launcher -NoBrowser
    if ($fixture.Setup -ne 1 -or $fixture.ImportAttempts -ne 2) { throw 'The launcher did not retry its initial import exactly once with setup cached.' }
    'Launcher rejects unrelated listeners, retries a partial import, and reuses setup and data on restart.'
} finally {
    $fullFixturePath = [IO.Path]::GetFullPath($fixturePath)
    $tempPrefix = [IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\', '/') + [IO.Path]::DirectorySeparatorChar
    if ($fullFixturePath.StartsWith($tempPrefix, [StringComparison]::OrdinalIgnoreCase) -and
        [IO.Path]::GetFileName($fullFixturePath) -match '^scholar-launcher-test-[a-f0-9]{32}$' -and
        (Test-Path -LiteralPath $fullFixturePath)) {
        Remove-Item -LiteralPath $fullFixturePath -Recurse
    }
}
