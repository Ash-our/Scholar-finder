#Requires -Version 7.0
$ErrorActionPreference = 'Stop'
$fixturePath = Join-Path ([IO.Path]::GetTempPath()) ('scholar-launcher-test-' + [guid]::NewGuid().ToString('N'))
$fixtureRuntime = Join-Path $fixturePath '.runtime'
$fixtureScripts = Join-Path $fixturePath 'scripts'
$setupLog = Join-Path $fixtureRuntime 'logs\setup.log'
$launchLog = Join-Path $fixtureRuntime 'logs\launcher.log'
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
    if ($Filter -eq "Name='java.exe'") { return }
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
Write-Output '[info] compile details'
Write-Warning 'bundle details'
if ($fixture.FailSetup) { throw 'Example failed build.' }
$fixture.Setup++
New-Item -ItemType Directory -Path (Join-Path $fixturePath 'target'), (Join-Path $fixturePath 'frontend\dist') -Force | Out-Null
Set-Content -LiteralPath (Join-Path $fixturePath 'target\runtime-classpath.txt') -Value 'fixture'
Set-Content -LiteralPath (Join-Path $fixturePath 'frontend\dist\index.html') -Value 'fixture'
Set-Content -LiteralPath (Join-Path $fixtureRuntime 'java-home.txt') -Value 'fixture'
'@ | Set-Content -LiteralPath (Join-Path $fixtureScripts 'Setup-Project.ps1')
    @'
Write-Output 'Service process IDs'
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
param([int]$Port, [switch]$SkipBuild, [switch]$ServicesReady)
if (-not ($SkipBuild -and $ServicesReady -and $fixture.Services)) { throw 'The launcher repeated a completed startup stage.' }
Write-Output 'Worker details'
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

    $fixtureKafka = Join-Path $fixtureRuntime 'kafka-data'
    $fixturePartitions = @{
        'scholarships.launcher.raw.demo-0' = @{ '00000000000000000000.log' = ''; '00000000000000000000.index' = 'index' }
        'scholarships.launcher.raw.demo-1' = @{ '00000000000000000000.log' = 'event' }
        'scholarships.launcher.raw-0' = @{ '00000000000000000000.log' = ''; 'partition.metadata' = 'metadata' }
        'scholarships.launcher.raw-1' = @{ '00000000000000000050.log' = '' }
        'unrelated-topic-0' = @{ '00000000000000000000.log' = '' }
    }
    foreach ($partition in $fixturePartitions.GetEnumerator()) {
        $partitionPath = Join-Path $fixtureKafka $partition.Key
        New-Item -ItemType Directory -Path $partitionPath -Force | Out-Null
        foreach ($partitionFile in $partition.Value.GetEnumerator()) {
            [IO.File]::WriteAllText((Join-Path $partitionPath $partitionFile.Key), $partitionFile.Value)
        }
    }
    [IO.File]::WriteAllText((Join-Path $fixtureKafka 'meta.properties'), 'fixture')

    $fixture.ForeignPort = $false
    $fixture.FailSetup = $true
    try {
        & $launcher -NoBrowser
        throw 'The launcher ignored a failed setup.'
    } catch {
        if ($_.Exception.Message -ne 'Example failed build.') { throw }
    }
    if ($fixture.Services -or (Get-Content -Raw -LiteralPath $setupLog) -notmatch 'Example failed build') {
        throw 'Build failure was not logged before service startup.'
    }
    $fixture.FailSetup = $false
    try {
        $startup = [Collections.Generic.List[string]]::new()
        & $launcher -NoBrowser *>&1 | ForEach-Object { $startup.Add("$_") }
        throw 'The site started despite an interrupted snapshot import.'
    } catch {
        if ($_.Exception.Message -ne 'Example interrupted import.') { throw }
    }
    if ($startup -match 'compile details|bundle details|Service process IDs') {
        throw 'Verbose build or service output leaked into the launcher.'
    }
    if ($startup -notcontains "Details: $launchLog" -or (Get-Content -Raw -LiteralPath $launchLog) -notmatch 'Example interrupted import') {
        throw 'The startup error lost its diagnostic log.'
    }
    if ($fixture.Site) { throw 'The site started with only part of its initial catalogue.' }
    $fixtureSafePartition = 'scholarships.launcher.raw.demo-0'
    $fixtureArchive = @(Get-ChildItem -LiteralPath $fixtureRuntime -Directory -Filter 'kafka-empty-partitions-*')
    if ($fixtureArchive.Count -ne 1 -or
        -not (Test-Path -LiteralPath (Join-Path $fixtureArchive[0].FullName "$fixtureSafePartition\00000000000000000000.index"))) {
        throw 'The empty Kafka partition without metadata was not preserved in the archive.'
    }
    foreach ($partition in $fixturePartitions.Keys) {
        if ((Test-Path -LiteralPath (Join-Path $fixtureKafka $partition)) -eq ($partition -eq $fixtureSafePartition)) {
            throw "Unexpected Kafka recovery behavior for partition $partition."
        }
    }

    # An owned broker is now running. Never move its logs during a warm launcher run.
    $partitionPath = Join-Path $fixtureKafka $fixtureSafePartition
    New-Item -ItemType Directory -Path $partitionPath | Out-Null
    [IO.File]::WriteAllText((Join-Path $partitionPath '00000000000000000000.log'), '')
    & $launcher -NoBrowser
    $warm = @(& $launcher -NoBrowser *>&1)
    if ($warm.Count -ne 2 -or $warm[-1] -notlike 'Scholar Finder is ready*') { throw 'A repeat launch should only show start and ready.' }
    if ((Get-Content -Raw -LiteralPath $setupLog) -notmatch '(?s)compile details.*bundle details' -or
        (Get-Content -Raw -LiteralPath $launchLog) -notmatch '(?s)Service process IDs.*Worker details') {
        throw 'Verbose diagnostics were not retained for troubleshooting.'
    }
    if ($fixture.Setup -ne 1 -or $fixture.ImportAttempts -ne 2) { throw 'The launcher did not retry its initial import exactly once with setup cached.' }
    if (-not (Test-Path -LiteralPath $partitionPath)) { throw 'The launcher moved an active broker partition.' }
    'Launcher avoids unrelated listeners and data, recovers a never-written partition, retries a partial import, and reuses setup on restart.'
} finally {
    $fullFixturePath = [IO.Path]::GetFullPath($fixturePath)
    $tempPrefix = [IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\', '/') + [IO.Path]::DirectorySeparatorChar
    if ($fullFixturePath.StartsWith($tempPrefix, [StringComparison]::OrdinalIgnoreCase) -and
        [IO.Path]::GetFileName($fullFixturePath) -match '^scholar-launcher-test-[a-f0-9]{32}$' -and
        (Test-Path -LiteralPath $fullFixturePath)) {
        Remove-Item -LiteralPath $fullFixturePath -Recurse
    }
}
