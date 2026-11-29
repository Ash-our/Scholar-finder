param([int]$Port=8000)
$ErrorActionPreference='Stop'
$scholarRoot=Split-Path -Parent $PSScriptRoot
$scholarPrefix=[IO.Path]::GetFullPath($scholarRoot).TrimEnd('\')+'\'
$scholarPidFile=Join-Path $scholarRoot '.runtime\app-processes.json'
function Stop-ScholarAppTree([int]$ScholarProcessId){
    foreach($scholarChild in (Get-CimInstance Win32_Process -Filter "ParentProcessId=$ScholarProcessId" -ErrorAction SilentlyContinue)){
        Stop-ScholarAppTree $scholarChild.ProcessId
    }
    Stop-Process -Id $ScholarProcessId -ErrorAction SilentlyContinue
}
if(Test-Path -LiteralPath $scholarPidFile){
    $scholarEntries=Get-Content -LiteralPath $scholarPidFile -Raw|ConvertFrom-Json -AsHashtable
    foreach($scholarEntry in $scholarEntries.GetEnumerator()){
        $scholarProcess=Get-CimInstance Win32_Process -Filter "ProcessId=$([int]$scholarEntry.Value)" -ErrorAction SilentlyContinue
        if(-not $scholarProcess){continue}
        $scholarExeOwned=$scholarProcess.ExecutablePath -and $scholarProcess.ExecutablePath.StartsWith($scholarPrefix,[StringComparison]::OrdinalIgnoreCase)
        $scholarCommandOwned=$scholarProcess.CommandLine -and $scholarProcess.CommandLine.Contains($scholarPrefix,[StringComparison]::OrdinalIgnoreCase)
        if(-not($scholarExeOwned -or $scholarCommandOwned)){throw "Refused reused/unrelated process ID for $($scholarEntry.Key)."}
        Stop-ScholarAppTree $scholarProcess.ProcessId
        Write-Output ('Stopped managed app: '+$scholarEntry.Key)
    }
    @{}|ConvertTo-Json|Set-Content -LiteralPath $scholarPidFile -Encoding utf8
}
& (Join-Path $PSScriptRoot 'Start-Project.ps1') -Port $Port
