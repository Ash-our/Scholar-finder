param([int]$Port=8000,[switch]$SkipBuild,[switch]$ServicesReady)
$ErrorActionPreference='Stop'
$scholarRoot=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'Scala-Environment.ps1')
$scholarRuntime=Join-Path $scholarRoot '.runtime'
$scholarLogs=Join-Path $scholarRuntime 'logs'
New-Item -ItemType Directory -Force -Path $scholarLogs|Out-Null
Push-Location $scholarRoot
try {
    $scholarClasspathFile=Join-Path $scholarRoot 'target\runtime-classpath.txt'
    $scholarNeedsBuild=-not(Test-Path -LiteralPath $scholarClasspathFile)
    if(-not $scholarNeedsBuild -and -not $SkipBuild){
        $scholarBuilt=(Get-Item -LiteralPath $scholarClasspathFile).LastWriteTimeUtc
        $scholarNeedsBuild=[bool](Get-ChildItem -LiteralPath (Join-Path $scholarRoot 'scala\src\main') -File -Recurse|Where-Object LastWriteTimeUtc -GT $scholarBuilt|Select-Object -First 1)
        if((Get-Item -LiteralPath (Join-Path $scholarRoot 'build.sbt')).LastWriteTimeUtc -gt $scholarBuilt){$scholarNeedsBuild=$true}
    }
    if($scholarNeedsBuild){& (Join-Path $PSScriptRoot 'Build-Scala.ps1')}
    if(-not(Test-Path -LiteralPath 'frontend\dist\index.html')){throw 'Build frontend first: cd frontend; npm run build'}
    if(-not $ServicesReady){& (Join-Path $PSScriptRoot 'Start-LocalServices.ps1')}
    $scholarReady=$false
    for($scholarAttempt=0;$scholarAttempt -lt 15;$scholarAttempt++){
        try {& (Join-Path $PSScriptRoot 'Invoke-Scala.ps1') init *> (Join-Path $scholarLogs 'init.log');$scholarReady=$true;break}
        catch {Start-Sleep -Seconds 2}
    }
    if(-not $scholarReady){throw 'Kafka/Mongo initialization failed; inspect .runtime/logs/init.log.'}
    $scholarOwnedPath=Join-Path $scholarRuntime 'app-processes.json'
    $scholarOwned=@{}
    if(Test-Path -LiteralPath $scholarOwnedPath){$scholarOwned=Get-Content -LiteralPath $scholarOwnedPath -Raw|ConvertFrom-Json -AsHashtable}
    function Start-ScholarWorker([string]$Name,[string[]]$CommandArguments){
        $scholarArgFile=Join-Path $scholarRuntime ("scala-$Name.args")
        $scholarExisting=Get-CimInstance Win32_Process -Filter "Name='java.exe'"|Where-Object {
            $_.ExecutablePath -eq $scholarJava -and $_.CommandLine -and $_.CommandLine.Contains($scholarArgFile,[StringComparison]::OrdinalIgnoreCase)
        }|Select-Object -First 1
        if($scholarExisting){$scholarOwned[$Name]=$scholarExisting.ProcessId;return}
        New-ScholarJavaArguments $scholarArgFile $CommandArguments
        $scholarPriorStopShell = $env:SM_LOCAL_STOP_POWERSHELL
        try {
            if ($Name -eq 'api') { $env:SM_LOCAL_STOP_POWERSHELL = Join-Path $PSHOME 'pwsh.exe' }
            else { $env:SM_LOCAL_STOP_POWERSHELL = $null }
            $scholarWorker=Start-Process -FilePath $scholarJava -ArgumentList ('"@'+$scholarArgFile+'"') -WorkingDirectory $scholarRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $scholarLogs "$Name.out.log") -RedirectStandardError (Join-Path $scholarLogs "$Name.err.log")
        } finally { $env:SM_LOCAL_STOP_POWERSHELL = $scholarPriorStopShell }
        $scholarOwned[$Name]=$scholarWorker.Id
        $scholarOwned|ConvertTo-Json|Set-Content -LiteralPath $scholarOwnedPath -Encoding utf8
    }
    $scholarApiUp=$false
    if(Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue){
        try {
            $scholarHealth=Invoke-RestMethod "http://127.0.0.1:$Port/api/health" -NoProxy -TimeoutSec 3
            $scholarApiUp=$scholarHealth.application -eq 'scholarship-map' -and $scholarHealth.implementation -eq 'Scala'
        }catch{}
        if(-not $scholarApiUp){throw "Port $Port is occupied. Stop the existing app or choose -Port."}
    }
    Start-ScholarWorker 'streaming' @('stream')
    Start-ScholarWorker 'collectors' @('collect','--watch','--interval','21600')
    Start-ScholarWorker 'batch' @('batch','--watch','--interval','900')
    if(-not $scholarApiUp){Start-ScholarWorker 'api' @('serve','--host','127.0.0.1','--port',"$Port")}
    $scholarOwned|ConvertTo-Json|Set-Content -LiteralPath $scholarOwnedPath -Encoding utf8
    $scholarConfirmed=$false
    for($scholarAttempt=0;$scholarAttempt -lt 30;$scholarAttempt++){
        try {
            $scholarHealth=Invoke-RestMethod "http://127.0.0.1:$Port/api/health" -NoProxy -TimeoutSec 2
            if($scholarHealth.application -eq 'scholarship-map' -and $scholarHealth.implementation -eq 'Scala'){$scholarConfirmed=$true;break}
        }catch{}
        Start-Sleep -Milliseconds 500
    }
    if(-not $scholarConfirmed){throw 'Scala API did not become healthy; inspect .runtime/logs/api.err.log.'}
    Write-Output "Scholarship Map (Scala): http://127.0.0.1:$Port"
    Write-Output 'Real sources poll every 6 hours, Spark consumes Kafka continuously, SQL/MinHash runs every 15 minutes.'
}finally{Pop-Location}
