param([Parameter(ValueFromRemainingArguments=$true)][string[]]$Arguments)
$ErrorActionPreference = 'Stop'
$scholarRoot = Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'Scala-Environment.ps1')
$scholarClasspathFile = Join-Path $scholarRoot 'target\runtime-classpath.txt'
if (-not (Test-Path -LiteralPath $scholarClasspathFile)) { & (Join-Path $PSScriptRoot 'Build-Scala.ps1') }
# Java argument files avoid Windows' command-line length limit for Spark jars.
$scholarArgumentFile = Join-Path $scholarRoot ('.runtime\java-' + [guid]::NewGuid().ToString('N') + '.args')
New-ScholarJavaArguments $scholarArgumentFile $Arguments
Push-Location $scholarRoot
try { & $scholarJava "@$scholarArgumentFile"; if ($LASTEXITCODE -ne 0) { throw "Scala command failed with exit code $LASTEXITCODE." } }
finally { Pop-Location; Remove-Item -LiteralPath $scholarArgumentFile -ErrorAction SilentlyContinue }
