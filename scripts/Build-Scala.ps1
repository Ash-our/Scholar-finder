param([string[]]$Tasks = @('compile','writeRuntimeClasspath'))
$ErrorActionPreference = 'Stop'
$scholarRoot = Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'Scala-Environment.ps1')
$scholarVersion = ((Get-Content -LiteralPath (Join-Path $scholarRoot 'project\build.properties') -Raw).Trim() -split '=',2)[1]
$scholarLauncher = Join-Path $scholarNativeRuntime "sbt-launch-$scholarVersion.jar"
if (-not (Test-Path -LiteralPath $scholarLauncher)) {
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $scholarLauncher) | Out-Null
    $scholarUrl = "https://repo.maven.apache.org/maven2/org/scala-sbt/sbt-launch/$scholarVersion/sbt-launch-$scholarVersion.jar"
    Invoke-WebRequest $scholarUrl -OutFile "$scholarLauncher.partial"
    # SHA-256 pinned after corroborating Maven Central's published SHA-1.
    if ($scholarVersion -ne '1.13.1') { throw 'Update and verify the pinned launcher digest before changing sbt version.' }
    $scholarExpected = 'b73aabc037a4b6e06b5d07d36edd026a97c3ac11c2f7e0d6f581d8efa47472e8'
    if ((Get-FileHash -LiteralPath "$scholarLauncher.partial" -Algorithm SHA256).Hash -ne $scholarExpected) { throw 'sbt launcher SHA256 mismatch.' }
    Move-Item -LiteralPath "$scholarLauncher.partial" -Destination $scholarLauncher -Force
}
$scholarRepositories = Join-Path $scholarRoot '.runtime\sbt-repositories'
$scholarCacheArgs = @()
if ($env:SM_LAUNCHER_CACHE) {
    $scholarCacheArgs = @(
        ('-Dsbt.boot.directory=' + (Join-Path $env:SM_LAUNCHER_CACHE 'sbt-boot')),
        ('-Dsbt.global.base=' + (Join-Path $env:SM_LAUNCHER_CACHE 'sbt-global')),
        ('-Dsbt.ivy.home=' + (Join-Path $env:SM_LAUNCHER_CACHE 'ivy'))
    )
}
@"
[repositories]
local
maven-central: https://repo.maven.apache.org/maven2/
"@ | Set-Content -LiteralPath $scholarRepositories -Encoding ascii
Push-Location $scholarRoot
try {
    & $scholarJava '-Xms128m' '-Xmx2g' '-XX:ActiveProcessorCount=4' '-Dfile.encoding=UTF-8' '-Dsbt.supershell=false' '-Dsbt.log.noformat=true' '-Dsbt.override.build.repos=true' "-Dsbt.repository.config=$scholarRepositories" @scholarCacheArgs '-jar' $scholarLauncher @Tasks
    if ($LASTEXITCODE -ne 0) { throw "Scala build failed with exit code $LASTEXITCODE." }
} finally { Pop-Location }
