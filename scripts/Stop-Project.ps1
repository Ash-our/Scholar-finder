param([switch]$LocalOnly, [string]$PreviousCheckout)
$ErrorActionPreference = 'Stop'
$scholarRoot = if ($PreviousCheckout) { $PreviousCheckout } else { Split-Path -Parent $PSScriptRoot }
$scholarPrefix = $scholarRoot.TrimEnd('\') + '\'
if(-not $LocalOnly -and -not $PreviousCheckout -and (Test-Path -LiteralPath (Join-Path $scholarRoot '.runtime\public-preview.json'))){& (Join-Path $PSScriptRoot 'Stop-PublicPreview.ps1')}
$scholarMongoData = if ($env:SM_LAUNCHER_STATE) { Join-Path $env:SM_LAUNCHER_STATE 'mongo-data' } else { Join-Path $scholarPrefix '.runtime\mongo-data' }
function Stop-ScholarTree([int]$ScholarProcessId) {
    # An API-started stop script is itself a child of the project API.
    if ($ScholarProcessId -eq $PID) { return }
    $scholarChildren = Get-CimInstance Win32_Process -Filter "ParentProcessId=$ScholarProcessId" -ErrorAction SilentlyContinue
    foreach ($scholarChild in $scholarChildren) {
        # The managed root is validated before stopping its descendants.
        Stop-ScholarTree $scholarChild.ProcessId
    }
    $scholarTarget = Get-Process -Id $ScholarProcessId -ErrorAction SilentlyContinue
    if ($scholarTarget) {
        Stop-Process -InputObject $scholarTarget -ErrorAction Stop
        if (-not $scholarTarget.WaitForExit(5000)) { throw "Project process $ScholarProcessId did not stop." }
    }
}
$scholarOwnedProcesses = foreach ($scholarPidFile in @('.runtime\app-processes.json','.runtime\services.json')) {
    $scholarPidPath = Join-Path $scholarRoot $scholarPidFile
    if (-not (Test-Path -LiteralPath $scholarPidPath)) { continue }
    $scholarEntries = Get-Content -LiteralPath $scholarPidPath -Raw | ConvertFrom-Json -AsHashtable
    foreach ($scholarEntry in $scholarEntries.GetEnumerator()) {
        $scholarProcessId = [int]$scholarEntry.Value
        $scholarProcess = Get-CimInstance Win32_Process -Filter "ProcessId=$scholarProcessId" -ErrorAction SilentlyContinue
        if (-not $scholarProcess) { continue }
        # A reused process ID is insufficient. Require the expected executable
        # and an exact argument referring to the managed files in this checkout.
        $scholarMatch = switch ($scholarEntry.Key) {
            { $_ -in 'api', 'streaming', 'collectors', 'batch' } { 'java.exe', ('@' + (Join-Path $scholarPrefix ".runtime\scala-$_.args")) }
            'kafka' { 'java.exe', (Join-Path $scholarPrefix '.runtime\kafka.properties') }
            'mongo' { 'mongod.exe', $scholarMongoData }
        }
        if ($scholarMatch -and $scholarProcess.ExecutablePath -and $scholarProcess.CommandLine -and
            [IO.Path]::GetFileName($scholarProcess.ExecutablePath) -eq $scholarMatch[0] -and
            $scholarProcess.CommandLine -match ('(?:^|[\s"])' + [regex]::Escape($scholarMatch[1]) + '(?=$|[\s"])')) {
            [pscustomobject]@{ Name = $scholarEntry.Key; Id = $scholarProcessId }
        }
    }
}
if ($LocalOnly -and -not ($scholarOwnedProcesses | Where-Object Name -eq 'api')) {
    throw 'The managed local API could not be identified.'
}
foreach ($scholarOwned in ($scholarOwnedProcesses | Sort-Object {
    if ($PreviousCheckout) { $_.Name -in @('mongo', 'kafka') } else { $_.Name -eq 'api' }
})) {
    Stop-ScholarTree $scholarOwned.Id
    Write-Output ('Stopped project process: ' + $scholarOwned.Name)
}
Write-Output 'Stored data and checkpoints were retained.'
