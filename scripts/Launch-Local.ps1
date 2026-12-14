#Requires -Version 7.0
param([switch]$NoBrowser, [string]$PreviousCheckout)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$scholarRoot = Split-Path -Parent $PSScriptRoot
$scholarRuntime = Join-Path $scholarRoot '.runtime'
$scholarAppUrl = 'http://127.0.0.1:8000'
$scholarPorts = @{ 8000 = 'api'; 9092 = 'kafka'; 9093 = 'kafka'; 27017 = 'mongo' }

function Get-ScholarListenerState([string]$Runtime = $scholarRuntime, [string]$State = $scholarStateDirectory) {
    $scholarServiceFile = Join-Path $Runtime 'services.json'
    $scholarAppFile = Join-Path $Runtime 'app-processes.json'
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
        $scholarPrefix = $State.TrimEnd('\') + '\'
        $scholarCommandHint = switch ($scholarName) {
            api { Join-Path $Runtime 'scala-api.args' }
            kafka { Join-Path $Runtime 'kafka.properties' }
            mongo { Join-Path $State 'mongo-data' }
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

function Move-EmptyScholarKafkaPartitions {
    $scholarData = Get-Item -LiteralPath (Join-Path $scholarStateDirectory 'kafka-data') -ErrorAction SilentlyContinue
    if (-not $scholarData -or -not $scholarData.PSIsContainer) { return }
    $scholarRuntimeFolder = Get-Item -LiteralPath $scholarStateDirectory
    if (($scholarData.Attributes -band [IO.FileAttributes]::ReparsePoint) -or
        ($scholarRuntimeFolder.Attributes -band [IO.FileAttributes]::ReparsePoint)) { return }
    $scholarClusterInfo = Get-Item -LiteralPath (Join-Path $scholarData.FullName 'meta.properties') -ErrorAction SilentlyContinue
    if (-not $scholarClusterInfo -or $scholarClusterInfo.PSIsContainer -or
        ($scholarClusterInfo.Attributes -band [IO.FileAttributes]::ReparsePoint)) { return }

    $scholarKafkaConfig = Join-Path $scholarRuntime 'kafka.properties'
    $scholarRunning = Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object {
        $_.CommandLine -and $_.CommandLine.Contains(' kafka.Kafka ', [StringComparison]::Ordinal) -and
        $_.CommandLine.Contains($scholarKafkaConfig, [StringComparison]::OrdinalIgnoreCase)
    } | Select-Object -First 1
    if ($scholarRunning) { return }

    $scholarTopic = [regex]::Escape($env:SM_KAFKA_TOPIC)
    $scholarArchive = Join-Path $scholarRuntimeFolder.FullName ('kafka-empty-partitions-' + [guid]::NewGuid().ToString('N'))
    foreach ($scholarPartition in Get-ChildItem -LiteralPath $scholarData.FullName -Directory) {
        if ($scholarPartition.Name -cnotmatch "^$scholarTopic(?:\.demo)?-[0-9]+$" -or
            ($scholarPartition.Attributes -band [IO.FileAttributes]::ReparsePoint)) { continue }

        # A local Kafka crash can leave a new partition before partition.metadata is flushed.
        # Preserve only a never-written partition's initial files before Kafka opens handles.
        $scholarFiles = @(Get-ChildItem -LiteralPath $scholarPartition.FullName -Force)
        $scholarEmptyLog = $scholarFiles | Where-Object { $_.Name -ceq '00000000000000000000.log' -and $_.Length -eq 0 }
        $scholarUnexpected = $scholarFiles | Where-Object {
            $_.PSIsContainer -or ($_.Attributes -band [IO.FileAttributes]::ReparsePoint) -or
            $_.Name -cnotmatch '^(00000000000000000000\.(log|index|timeindex)|leader-epoch-checkpoint)$' -or
            ($_.Name -ceq 'leader-epoch-checkpoint' -and $_.Length -ne 0)
        }
        if (-not $scholarEmptyLog -or $scholarUnexpected) { continue }

        [IO.Directory]::CreateDirectory($scholarArchive) | Out-Null
        [IO.Directory]::Move($scholarPartition.FullName, (Join-Path $scholarArchive $scholarPartition.Name))
        Write-Output "Preserved an empty Kafka partition in $scholarArchive."
    }
}

function Get-ScholarReleaseRuntime([string]$Release) {
    if ($Release -cnotmatch '^[a-f0-9]{20}$') { throw 'The Scholar Finder release identifier is invalid.' }
    $scholarRelease = Join-Path $scholarReleases $Release
    $scholarCheckout = Join-Path $scholarRelease 'scholar-finder'
    $scholarFolder = Join-Path $scholarCheckout '.runtime'
    foreach ($scholarPath in @($scholarReleases, $scholarRelease, $scholarCheckout, $scholarFolder)) {
        $scholarItem = Get-Item -LiteralPath $scholarPath -Force
        if (-not $scholarItem.PSIsContainer -or ($scholarItem.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
            throw 'Scholar Finder cannot reuse state from a linked release folder.'
        }
    }
    $scholarMarker = Join-Path $scholarRelease '.scholar-finder-install'
    $scholarHash = Get-Item -LiteralPath $scholarMarker -Force
    if ($scholarHash.PSIsContainer -or ($scholarHash.Attributes -band [IO.FileAttributes]::ReparsePoint) -or
        $scholarHash.Length -ne 64 -or [IO.File]::ReadAllText($scholarMarker) -cnotmatch "^$Release[a-f0-9]{44}$") {
        throw 'Scholar Finder cannot reuse state from an unrecognized release.'
    }
    $scholarFolder
}

function Get-ScholarStateOwner([string]$Runtime) {
    $scholarStateMarker = Join-Path $Runtime 'launcher-state.txt'
    $scholarItem = Get-Item -LiteralPath $scholarStateMarker -Force -ErrorAction SilentlyContinue
    if (-not $scholarItem) { return }
    if ($scholarItem.PSIsContainer -or ($scholarItem.Attributes -band [IO.FileAttributes]::ReparsePoint) -or
        $scholarItem.Length -ne 20) { throw 'The stored Scholar Finder state location is invalid.' }
    [IO.File]::ReadAllText($scholarStateMarker)
}

New-Item -ItemType Directory -Path $scholarRuntime -Force | Out-Null
try {
    $scholarLock = [IO.File]::Open((Join-Path $scholarRuntime 'launcher.lock'), [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
} catch [IO.IOException] {
    throw 'Scholar Finder is already starting. Check the first window.'
}

$scholarPriorLauncherState = $env:SM_LAUNCHER_STATE
$scholarLog = $null
try {
    $scholarStateDirectory = $scholarRuntime
    $scholarSwitching = $false
    $scholarLogs = Join-Path $scholarRuntime 'logs'
    New-Item -ItemType Directory -Path $scholarLogs -Force | Out-Null
    $scholarLaunchLog = Join-Path $scholarLogs 'launcher.log'
    $scholarSetupLog = Join-Path $scholarLogs 'setup.log'
    foreach ($path in @($scholarLogs, $scholarLaunchLog, $scholarSetupLog)) {
        if ((Get-Item -LiteralPath $path -Force -ErrorAction SilentlyContinue).Attributes -band [IO.FileAttributes]::ReparsePoint) {
            throw 'Scholar Finder cannot use linked log files or folders.'
        }
    }
    $scholarLog = $scholarLaunchLog
    "Starting Scholar Finder at $([DateTime]::UtcNow.ToString('o'))" > $scholarLog
    $scholarReleases = Split-Path -Parent (Split-Path -Parent $scholarRoot)
    $scholarStateOwner = Get-ScholarStateOwner $scholarRuntime
    if ($PreviousCheckout) {
        $PreviousCheckout = [IO.Path]::GetFullPath($PreviousCheckout)
        $scholarPriorRelease = Split-Path -Leaf (Split-Path -Parent $PreviousCheckout)
        $scholarPriorRuntime = Get-ScholarReleaseRuntime $scholarPriorRelease
        if ((Split-Path -Parent $scholarPriorRuntime) -ne $PreviousCheckout -or $PreviousCheckout -eq $scholarRoot) {
            throw 'The previous Scholar Finder checkout is outside this installation.'
        }
        $scholarPriorOwner = Get-ScholarStateOwner $scholarPriorRuntime
        if (-not $scholarPriorOwner) { $scholarPriorOwner = $scholarPriorRelease }
        if ($scholarStateOwner -and $scholarStateOwner -cne $scholarPriorOwner) {
            throw 'The new release already belongs to different Scholar Finder data.'
        }
        if (-not $scholarStateOwner) {
            foreach ($scholarName in @('mongo-data', 'kafka-data', 'checkpoints')) {
                if (Test-Path -LiteralPath (Join-Path $scholarRuntime $scholarName)) {
                    throw 'The new release already contains independent Scholar Finder data.'
                }
            }
            $scholarStateOwner = $scholarPriorOwner
            $scholarStateDirectory = Get-ScholarReleaseRuntime $scholarStateOwner
            $scholarTemporary = Join-Path $scholarRuntime ('launcher-state-' + [guid]::NewGuid().ToString('N'))
            try {
                [IO.File]::WriteAllText($scholarTemporary, $scholarStateOwner)
                [IO.File]::Move($scholarTemporary, (Join-Path $scholarRuntime 'launcher-state.txt'))
            } finally { [IO.File]::Delete($scholarTemporary) }
        }
    }
    if ($scholarStateOwner) { $scholarStateDirectory = Get-ScholarReleaseRuntime $scholarStateOwner }
    foreach ($scholarName in @('mongo-data', 'kafka-data', 'checkpoints')) {
        $scholarItem = Get-Item -LiteralPath (Join-Path $scholarStateDirectory $scholarName) -Force -ErrorAction SilentlyContinue
        if ($scholarItem -and (-not $scholarItem.PSIsContainer -or ($scholarItem.Attributes -band [IO.FileAttributes]::ReparsePoint))) {
            throw 'Scholar Finder cannot run with linked database or checkpoint folders.'
        }
    }

    # This launch process owns its configuration even when a shell or .env file points elsewhere.
    $env:SM_ROOT = $scholarRoot
    $env:SM_JAVA_HOME = $null
    $env:SM_LAUNCHER_STATE = $scholarStateDirectory
    $env:SM_MONGO_URI = 'mongodb://127.0.0.1:27017'
    $env:SM_MONGO_DATABASE = 'scholarshipmap_launcher'
    $env:SM_KAFKA_BOOTSTRAP = '127.0.0.1:9092'
    $env:SM_KAFKA_TOPIC = 'scholarships.launcher.raw'
    $env:SM_CHECKPOINT_DIR = Join-Path $scholarStateDirectory 'checkpoints'
    $env:SM_CORS_ORIGINS = $scholarAppUrl
    $env:SM_SPARK_MASTER = 'local[2]'
    $env:SPARK_LOCAL_IP = '127.0.0.1'

    if ($PreviousCheckout) {
        try { $null = Get-ScholarListenerState $scholarPriorRuntime $scholarStateDirectory }
        catch { $scholarSwitching = (Get-ScholarListenerState).Count -gt 0 }
    } else { $null = Get-ScholarListenerState }
    $scholarSetupMarker = Join-Path $scholarRuntime 'launcher-setup.complete'
    $scholarBuildMarker = Join-Path $scholarRuntime 'launcher-build.complete'
    if ((-not (Test-Path -LiteralPath $scholarSetupMarker) -and -not (Test-Path -LiteralPath $scholarBuildMarker)) -or
        -not (Test-Path -LiteralPath (Join-Path $scholarRoot 'target\runtime-classpath.txt')) -or
        -not (Test-Path -LiteralPath (Join-Path $scholarRoot 'frontend\dist\index.html')) -or
        -not (Test-Path -LiteralPath (Join-Path $scholarRuntime 'java-home.txt'))) {
        Write-Output 'Setting up Scholar Finder. This can take a few minutes...'
        $scholarLog = $scholarSetupLog
        & (Join-Path $PSScriptRoot 'Setup-Project.ps1') *> $scholarLog
        [IO.File]::WriteAllText($scholarBuildMarker, '')
        $scholarLog = $scholarLaunchLog
    }

    if ($PreviousCheckout) {
        if (-not $scholarSwitching) {
            $null = Get-ScholarListenerState $scholarPriorRuntime $scholarStateDirectory
            & (Join-Path $PSScriptRoot 'Stop-Project.ps1') -PreviousCheckout $PreviousCheckout *>> $scholarLog
        }
        $scholarSwitching = $true
    }

    Write-Output 'Starting Scholar Finder...'
    $scholarListeners = Get-ScholarListenerState
    if (-not ($scholarListeners.ContainsKey(9092) -or $scholarListeners.ContainsKey(9093))) {
        Move-EmptyScholarKafkaPartitions *>> $scholarLog
    }
    & (Join-Path $PSScriptRoot 'Start-LocalServices.ps1') *>> $scholarLog
    $scholarServiceIds = Get-Content -LiteralPath (Join-Path $scholarRuntime 'services.json') -Raw | ConvertFrom-Json -AsHashtable
    $scholarDeadline = [DateTime]::UtcNow.AddMinutes(3)
    do {
        $scholarListeners = Get-ScholarListenerState
        if ($scholarListeners.ContainsKey(27017) -and $scholarListeners.ContainsKey(9092) -and $scholarListeners.ContainsKey(9093)) { break }
        foreach ($scholarService in @('mongo', 'kafka')) {
            if (-not $scholarServiceIds[$scholarService] -or -not (Get-Process -Id $scholarServiceIds[$scholarService] -ErrorAction SilentlyContinue)) {
                throw "The local $scholarService process stopped during startup. See the logs in $scholarRuntime\logs."
            }
        }
        Start-Sleep -Milliseconds 750
    } while ([DateTime]::UtcNow -lt $scholarDeadline)
    if (-not ($scholarListeners.ContainsKey(27017) -and $scholarListeners.ContainsKey(9092) -and $scholarListeners.ContainsKey(9093))) {
        throw "Local services did not start. See the logs in $scholarRuntime\logs."
    }

    $scholarScala = Join-Path $PSScriptRoot 'Invoke-Scala.ps1'
    $scholarState = (& $scholarScala stats 2>> $scholarLog) -join "`n" | ConvertFrom-Json
    if ($null -eq $scholarState.catalogue_records) { throw 'Could not read the local catalogue status.' }
    $scholarSeedPending = Join-Path $scholarStateDirectory 'launcher-seed.pending'
    if ($scholarState.catalogue_records -eq 0 -or (Test-Path -LiteralPath $scholarSeedPending)) {
        # Snapshot events have stable IDs, so an interrupted import can resume without duplicates.
        [IO.File]::WriteAllText($scholarSeedPending, '')
        Write-Output 'Loading the saved catalogue...'
        & $scholarScala import-snapshot *>> $scholarLog
        Remove-Item -LiteralPath $scholarSeedPending
    }

    & (Join-Path $PSScriptRoot 'Start-Project.ps1') -Port 8000 -SkipBuild -ServicesReady *>> $scholarLog
    if (-not (Get-ScholarListenerState).ContainsKey(8000)) { throw 'The local website did not start.' }
    $scholarHealth = Invoke-RestMethod "$scholarAppUrl/api/health" -NoProxy -TimeoutSec 4
    if ($scholarHealth.application -ne 'scholarship-map' -or $scholarHealth.implementation -ne 'Scala' -or
        $scholarHealth.database -ne $env:SM_MONGO_DATABASE) { throw 'The local website did not return its expected health status.' }
    if (-not (Test-Path -LiteralPath $scholarSetupMarker)) { [IO.File]::WriteAllText($scholarSetupMarker, '') }
    Write-Output "Scholar Finder is ready at $scholarAppUrl"
    if (-not $NoBrowser) { Start-Process -FilePath $scholarAppUrl }
} catch {
    if ($scholarSwitching) {
        try { & (Join-Path $PSScriptRoot 'Stop-Project.ps1') -PreviousCheckout $scholarRoot *>> $scholarLaunchLog }
        catch { Write-Warning "Could not stop the release that failed to start. $($_.Exception.Message)" }
    }
    if ($scholarLog) {
        "$($_.Exception.Message) $($_.ScriptStackTrace)" | Add-Content -LiteralPath $scholarLog -ErrorAction SilentlyContinue
        Write-Warning "Details: $scholarLog"
    }
    throw
} finally {
    $env:SM_LAUNCHER_STATE = $scholarPriorLauncherState
    $scholarLock.Dispose()
}
