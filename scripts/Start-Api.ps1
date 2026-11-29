param([int]$Port=8001)
$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'Scala-Environment.ps1')
if(Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue){throw "Port $Port is occupied."}
$scholarRuntime=Join-Path $scholarRoot '.runtime'
$scholarLogs=Join-Path $scholarRuntime 'logs'
New-Item -ItemType Directory -Force -Path $scholarLogs|Out-Null
$scholarArgumentFile=Join-Path $scholarRuntime "scala-api-$Port.args"
New-ScholarJavaArguments $scholarArgumentFile @('serve','--host','127.0.0.1','--port',"$Port")
$scholarApi=Start-Process -FilePath $scholarJava -ArgumentList ('"@'+$scholarArgumentFile+'"') -WorkingDirectory $scholarRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $scholarLogs "api-$Port.out.log") -RedirectStandardError (Join-Path $scholarLogs "api-$Port.err.log")
@{pid=$scholarApi.Id;port=$Port;args=$scholarArgumentFile}|ConvertTo-Json|Set-Content -LiteralPath (Join-Path $scholarRuntime "api-$Port.json") -Encoding utf8
for($scholarAttempt=0;$scholarAttempt -lt 30;$scholarAttempt++){
    try{
        $scholarHealth=Invoke-RestMethod "http://127.0.0.1:$Port/api/health" -TimeoutSec 2
        if($scholarHealth.application -eq 'scholarship-map' -and $scholarHealth.implementation -eq 'Scala'){Write-Output "http://127.0.0.1:$Port";return}
    }catch{}
    Start-Sleep -Milliseconds 500
}
throw "Scala API did not become healthy; inspect .runtime/logs/api-$Port.err.log."
