#Requires -Version 7.0
param([switch]$NoBrowser)

$ErrorActionPreference = 'Stop'
$scholarRoot = Split-Path -Parent $PSScriptRoot
$scholarRuntime = Join-Path $scholarRoot '.runtime'
$scholarAppUrl = 'http://127.0.0.1:8000'
$scholarPorts = @{ 8000 = 'api'; 9092 = 'kafka'; 9093 = 'kafka'; 27017 = 'mongo' }

function Get-ScholarListenerState {
    $scholarServiceFile = Join-Path $scholarRuntime 'services.json'
    $scholarAppFile = Join-Path $scholarRuntime 'app-processes.json'
    $scholarOwners = @{}
    if (Test-Path -LiteralPath $scholarServiceFile) {
        $scholarOwners = Get-Content -LiteralPath $scholarServiceFile -Raw | ConvertFrom-Json -AsHashtable
    }
    if (Test-Path -LiteralPath $scholarAppFile) {
        $scholarApp = Get-Content -LiteralPath $scholarAppFile -Raw | ConvertFrom-Json -AsHashtable
        $scholarOwners['api'] = $scholarApp['api']
    }

    $scholarFound = @{}
    $scholarListeners = Get-NetTCPConnection -State Listen | Where-Object {
        $scholarPorts.ContainsKey([int]$_.LocalPort) -and $_.LocalAddress -in @('127.0.0.1', '0.0.0.0', '::')
    }
    foreach ($scholarListener in $scholarListeners) {
        $scholarPort = [int]$scholarListener.LocalPort
        $scholarName = $scholarPorts[$scholarPort]
        $scholarProcessId = [int]$scholarListener.OwningProcess
        if ($scholarListener.LocalAddress -ne '127.0.0.1' -or $scholarProcessId -ne $scholarOwners[$scholarName]) {
            throw "Port $scholarPort is already in use by another application. Close it and open Scholar Finder again."
        }

        $scholarProcess = Get-CimInstance Win32_Process -Filter "ProcessId=$scholarProcessId"
        $scholarPrefix = $scholarRuntime.TrimEnd('\') + '\'
        $scholarCommandHint = switch ($scholarName) {
            api { Join-Path $scholarRuntime 'scala-api.args' }
            kafka { Join-Path $scholarRuntime 'kafka.properties' }
            mongo { Join-Path $scholarRuntime 'mongo-data' }
        }
        if (-not ($scholarProcess.ExecutablePath -and $scholarProcess.CommandLine -and
            $scholarProcess.ExecutablePath.StartsWith($scholarPrefix, [StringComparison]::OrdinalIgnoreCase) -and
            $scholarProcess.CommandLine.Contains($scholarCommandHint, [StringComparison]::OrdinalIgnoreCase))) {
            throw "The process on port $scholarPort could not be verified as part of this Scholar Finder installation."
        }
        $scholarFound[$scholarPort] = $true
    }
    return $scholarFound
}

New-Item -ItemType Directory -Path $scholarRuntime -Force | Out-Null
try {
    $scholarLock = [IO.File]::Open((Join-Path $scholarRuntime 'launcher.lock'), [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
} catch [IO.IOException] {
    throw 'Scholar Finder is already starting. Check the first window.'
}

try {
    # This launch process owns its configuration even when a shell or .env file points elsewhere.
    $env:SM_ROOT = $scholarRoot
    $env:SM_JAVA_HOME = $null
    $env:SM_MONGO_URI = 'mongodb://127.0.0.1:27017'
    $env:SM_MONGO_DATABASE = 'scholarshipmap_launcher'
    $env:SM_KAFKA_BOOTSTRAP = '127.0.0.1:9092'
    $env:SM_KAFKA_TOPIC = 'scholarships.launcher.raw'
    $env:SM_CHECKPOINT_DIR = Join-Path $scholarRuntime 'checkpoints'
    $env:SM_CORS_ORIGINS = $scholarAppUrl
    $env:SM_SPARK_MASTER = 'local[2]'
    $env:SPARK_LOCAL_IP = '127.0.0.1'

    $null = Get-ScholarListenerState
    $scholarSetupMarker = Join-Path $scholarRuntime 'launcher-setup.complete'
    if (-not (Test-Path -LiteralPath $scholarSetupMarker) -or
        -not (Test-Path -LiteralPath (Join-Path $scholarRoot 'target\runtime-classpath.txt')) -or
        -not (Test-Path -LiteralPath (Join-Path $scholarRoot 'frontend\dist\index.html')) -or
        -not (Test-Path -LiteralPath (Join-Path $scholarRuntime 'java-home.txt'))) {
        Write-Output 'Preparing Scholar Finder. The first setup downloads the runtime and may take several minutes.'
        & (Join-Path $PSScriptRoot 'Setup-Project.ps1')
        [IO.File]::WriteAllText($scholarSetupMarker, '')
    }

    Write-Output 'Starting local services...'
    $null = Get-ScholarListenerState
    & (Join-Path $PSScriptRoot 'Start-LocalServices.ps1')
    $scholarDeadline = [DateTime]::UtcNow.AddMinutes(1)
    do {
        $scholarListeners = Get-ScholarListenerState
        if ($scholarListeners.ContainsKey(27017) -and $scholarListeners.ContainsKey(9092) -and $scholarListeners.ContainsKey(9093)) { break }
        Start-Sleep -Milliseconds 750
    } while ([DateTime]::UtcNow -lt $scholarDeadline)
    if (-not ($scholarListeners.ContainsKey(27017) -and $scholarListeners.ContainsKey(9092) -and $scholarListeners.ContainsKey(9093))) {
        throw "Local services did not start. See the logs in $scholarRuntime\logs."
    }

    $scholarScala = Join-Path $PSScriptRoot 'Invoke-Scala.ps1'
    $scholarState = (& $scholarScala stats) -join "`n" | ConvertFrom-Json
    if ($null -eq $scholarState.catalogue_records) { throw 'Could not read the local catalogue status.' }
    $scholarSeedPending = Join-Path $scholarRuntime 'launcher-seed.pending'
    if ($scholarState.catalogue_records -eq 0 -or (Test-Path -LiteralPath $scholarSeedPending)) {
        # Snapshot events have stable IDs, so an interrupted import can resume without duplicates.
        [IO.File]::WriteAllText($scholarSeedPending, '')
        Write-Output 'Loading the saved catalogue...'
        & $scholarScala import-snapshot
        Remove-Item -LiteralPath $scholarSeedPending
    }

    & (Join-Path $PSScriptRoot 'Start-Project.ps1') -Port 8000 -SkipBuild
    if (-not (Get-ScholarListenerState).ContainsKey(8000)) { throw 'The local website did not start.' }
    $scholarHealth = Invoke-RestMethod "$scholarAppUrl/api/health" -NoProxy -TimeoutSec 4
    if ($scholarHealth.application -ne 'scholarship-map' -or $scholarHealth.implementation -ne 'Scala' -or
        $scholarHealth.database -ne $env:SM_MONGO_DATABASE) { throw 'The local website did not return its expected health status.' }
    Write-Output "Scholar Finder is ready at $scholarAppUrl"
    if (-not $NoBrowser) { Start-Process -FilePath $scholarAppUrl }
} finally {
    $scholarLock.Dispose()
}
