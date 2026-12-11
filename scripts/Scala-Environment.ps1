# Shared, process-local JVM environment. Dot-source from project launchers.
$scholarRoot = Split-Path -Parent $PSScriptRoot
$scholarJavaHome = $env:SM_JAVA_HOME
if (-not $scholarJavaHome) {
    $scholarJavaHomePath = Join-Path $scholarRoot '.runtime\java-home.txt'
    if (Test-Path -LiteralPath $scholarJavaHomePath) { $scholarJavaHome = (Get-Content -LiteralPath $scholarJavaHomePath -Raw).Trim() }
}
if (-not $scholarJavaHome) { $scholarJavaHome = $env:JAVA_HOME }
if (-not $scholarJavaHome -or -not (Test-Path -LiteralPath (Join-Path $scholarJavaHome 'bin\javac.exe'))) { throw 'A full Java 21 JDK is required. Run Setup-Project.ps1.' }
$scholarJava = Join-Path $scholarJavaHome 'bin\java.exe'
$env:JAVA_HOME = $scholarJavaHome
$env:SM_ROOT = $scholarRoot
$scholarModuleOptions = @(Get-Content -LiteralPath (Join-Path $scholarRoot 'infra\jvm.options') | Where-Object { $_.Trim() -and -not $_.StartsWith('#') })
if (-not $env:SPARK_LOCAL_IP) { $env:SPARK_LOCAL_IP = '127.0.0.1' }
$scholarNativeRuntime = if ($env:SM_LAUNCHER_STATE) { $env:SM_LAUNCHER_STATE } else { Join-Path $scholarRoot '.runtime' }
$scholarHadoop = Join-Path $scholarNativeRuntime 'hadoop'
$scholarNativeArguments = @("-Djava.library.path=$(Join-Path $scholarHadoop 'bin')")
if (Test-Path -LiteralPath (Join-Path $scholarHadoop 'bin\winutils.exe')) {
    $scholarNativeArguments += "-Dhadoop.home.dir=$scholarHadoop"
    $env:HADOOP_HOME = $scholarHadoop
    $env:PATH = (Join-Path $scholarHadoop 'bin') + [IO.Path]::PathSeparator + $env:PATH
}
function New-ScholarJavaArguments([string]$File,[string[]]$CommandArguments,[string]$MainClass='scholarshipmap.Main') {
    $scholarClasspathFile = Join-Path $scholarRoot 'target\runtime-classpath.txt'
    if (-not (Test-Path -LiteralPath $scholarClasspathFile)) { throw 'Run Build-Scala.ps1 first.' }
    $scholarClasspath = (Get-Content -LiteralPath $scholarClasspathFile -Raw).Trim()
    $scholarArguments = @('-Xms128m','-Xmx2g','-XX:ActiveProcessorCount=4','-Dfile.encoding=UTF-8','-Duser.timezone=UTC') + $scholarNativeArguments + $scholarModuleOptions + @('-cp',$scholarClasspath,$MainClass) + $CommandArguments
    $scholarEscaped = $scholarArguments | ForEach-Object { '"' + $_.Replace('\','\\').Replace('"','\"') + '"' }
    [IO.File]::WriteAllLines($File,$scholarEscaped,[Text.UTF8Encoding]::new($false))
}
