param([ValidateRange(1,65535)][int]$Port=8001)
$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'Scala-Environment.ps1')
$scholarStateFile=Join-Path $scholarRoot ".runtime\api-$Port.json"
if(-not(Test-Path -LiteralPath $scholarStateFile)){return}
$scholarState=Get-Content -LiteralPath $scholarStateFile -Raw|ConvertFrom-Json
$scholarExpectedArgs=Join-Path $scholarRoot ".runtime\scala-api-$Port.args"
if($scholarState.args -ne $scholarExpectedArgs){throw 'API ownership state does not match this checkout.'}
$scholarProcess=Get-CimInstance Win32_Process -Filter "ProcessId=$([int]$scholarState.pid)" -ErrorAction SilentlyContinue
if($scholarProcess){
    if($scholarProcess.ExecutablePath -ne $scholarJava -or -not $scholarProcess.CommandLine.Contains($scholarExpectedArgs,[StringComparison]::OrdinalIgnoreCase)){throw 'Refused reused/unrelated process ID.'}
    Stop-Process -Id $scholarProcess.ProcessId
}
Remove-Item -LiteralPath $scholarStateFile
