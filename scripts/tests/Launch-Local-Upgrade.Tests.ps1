#Requires -Version 7.0
$ErrorActionPreference = 'Stop'
$fixture = Join-Path ([IO.Path]::GetTempPath()) ('scholar-upgrade-test-' + [guid]::NewGuid().ToString('N'))
$oldId = '1' * 20
$newId = '2' * 20
$nextId = '3' * 20
$launchState = @{ Active = $oldId; Owner = $oldId; Fail = $true; Built = 0; StopOrder = @() }

function Get-TestCheckout([string]$Id) { Join-Path $fixture "releases\$Id\scholar-finder" }
function Get-TestRuntime([string]$Id) { Join-Path (Get-TestCheckout $Id) '.runtime' }
function Get-NetTCPConnection([string]$State) {
    if (-not $launchState.Active) { return }
    foreach ($listener in @(@(8000, 40023), @(27017, 40021), @(9092, 40022), @(9093, 40022))) {
        [pscustomobject]@{ LocalPort = $listener[0]; LocalAddress = '127.0.0.1'; OwningProcess = $listener[1] }
    }
}
function Get-CimInstance([string]$ClassName, [string]$Filter) {
    if (-not $launchState.Active -or $Filter -eq "Name='java.exe'") { return }
    $runtime = Get-TestRuntime $launchState.Active
    $state = Get-TestRuntime $launchState.Owner
    $exe, $argument = switch ($Filter) {
        'ProcessId=40021' { (Join-Path $state 'mongodb-test\bin\mongod.exe'), (Join-Path $state 'mongo-data') }
        'ProcessId=40022' { (Join-Path $state 'jdk-test\bin\java.exe'), (Join-Path $runtime 'kafka.properties') }
        'ProcessId=40023' { (Join-Path $state 'jdk-test\bin\java.exe'), (Join-Path $runtime 'scala-api.args') }
        default { throw "Unexpected process lookup $Filter" }
    }
    [pscustomobject]@{ ExecutablePath = $exe; CommandLine = $argument }
}
function Invoke-RestMethod { @{ application = 'scholarship-map'; implementation = 'Scala'; database = 'scholarshipmap_launcher' } }

try {
    foreach ($release in @($oldId, $newId, $nextId)) {
        $checkout = Get-TestCheckout $release
        $runtime = Get-TestRuntime $release
        $scriptDirectory = Join-Path $checkout 'scripts'
        New-Item -ItemType Directory -Path $scriptDirectory, $runtime -Force | Out-Null
        [IO.File]::WriteAllText((Join-Path (Split-Path -Parent $checkout) '.scholar-finder-install'), ($release + ('0' * 44)))
        [IO.File]::WriteAllText((Join-Path $runtime 'app-processes.json'), '{"api":40023}')
        [IO.File]::WriteAllText((Join-Path $runtime 'services.json'), '{"mongo":40021,"kafka":40022}')
        Copy-Item -LiteralPath (Join-Path $PSScriptRoot '..\Launch-Local.ps1') -Destination $scriptDirectory
        @'
if (-not $launchState.Active) { throw 'The old release was stopped before setup completed.' }
$launchState.Built++
$checkout = Split-Path -Parent $PSScriptRoot
New-Item -ItemType Directory -Path (Join-Path $checkout 'target'), (Join-Path $checkout 'frontend\dist') -Force | Out-Null
[IO.File]::WriteAllText((Join-Path $checkout 'target\runtime-classpath.txt'), 'fixture')
[IO.File]::WriteAllText((Join-Path $checkout 'frontend\dist\index.html'), 'fixture')
[IO.File]::WriteAllText((Join-Path $checkout '.runtime\java-home.txt'), 'fixture')
'@ | Set-Content -LiteralPath (Join-Path $scriptDirectory 'Setup-Project.ps1')
        @'
param([string]$PreviousCheckout)
$stopping = Split-Path -Leaf (Split-Path -Parent $PreviousCheckout)
if ($launchState.Active -and $launchState.Active -ne $stopping) { throw 'Stopped a different release.' }
$launchState.StopOrder += $stopping
$launchState.Active = $null
'@ | Set-Content -LiteralPath (Join-Path $scriptDirectory 'Stop-Project.ps1')
        @'
if ($launchState.Active) { throw 'Another release still owns the local ports.' }
$launchState.Active = Split-Path -Leaf (Split-Path -Parent (Split-Path -Parent $PSScriptRoot))
'@ | Set-Content -LiteralPath (Join-Path $scriptDirectory 'Start-LocalServices.ps1')
        @'
if ($args[0] -ne 'stats') { throw 'The upgrade tried to reseed existing data.' }
if ($env:SM_CHECKPOINT_DIR -ne (Join-Path (Get-TestRuntime $oldId) 'checkpoints')) { throw 'Spark lost its checkpoint location.' }
if (-not (Test-Path -LiteralPath (Join-Path $env:SM_LAUNCHER_STATE 'mongo-data\saved.fixture'))) { throw 'Mongo lost its saved data.' }
if ($launchState.Fail) { throw 'Injected startup failure.' }
'{"catalogue_records":15}'
'@ | Set-Content -LiteralPath (Join-Path $scriptDirectory 'Invoke-Scala.ps1')
        New-Item -ItemType File -Path (Join-Path $scriptDirectory 'Start-Project.ps1') | Out-Null
    }

    $old = Get-TestCheckout $oldId
    $oldData = Join-Path (Get-TestRuntime $oldId) 'mongo-data'
    New-Item -ItemType Directory -Path $oldData | Out-Null
    Set-Content -LiteralPath (Join-Path $oldData 'saved.fixture') -Value 'preserve'
    $candidate = Join-Path (Get-TestCheckout $newId) 'scripts\Launch-Local.ps1'
    try {
        & $candidate -NoBrowser -PreviousCheckout $old
        throw 'The injected failure was missed.'
    } catch {
        if ($_.Exception.Message -ne 'Injected startup failure.') { throw }
    }
    $setupMarker = Join-Path (Get-TestRuntime $newId) 'launcher-setup.complete'
    if ($launchState.Active -or (Test-Path -LiteralPath $setupMarker) -or
        ($launchState.StopOrder -join ',') -ne "$oldId,$newId") { throw 'The failed upgrade left the candidate active.' }
    if ((Get-Content -LiteralPath (Join-Path $oldData 'saved.fixture')) -ne 'preserve') { throw 'The old release lost its data.' }

    # Simulate the old launcher restarting after the candidate failed.
    $launchState.Active = $oldId
    $launchState.Fail = $false
    & $candidate -NoBrowser -PreviousCheckout $old
    if ($launchState.Built -ne 1 -or -not (Test-Path -LiteralPath $setupMarker)) { throw 'Retry discarded a completed build.' }

    $next = Join-Path (Get-TestCheckout $nextId) 'scripts\Launch-Local.ps1'
    & $next -NoBrowser -PreviousCheckout (Get-TestCheckout $newId)
    if ($launchState.Active -ne $nextId -or (Get-Content -Raw -LiteralPath (Join-Path (Get-TestRuntime $nextId) 'launcher-state.txt')) -ne $oldId) {
        throw 'A later upgrade lost the initial installation data.'
    }
    'Upgrade builds before stopping, keeps one data owner, recovers from failed startup, and reuses its completed build.'
} finally {
    $fixturePath = [IO.Path]::GetFullPath($fixture)
    $fixturePrefix = [IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\', '/') + [IO.Path]::DirectorySeparatorChar
    if ($fixturePath.StartsWith($fixturePrefix, [StringComparison]::OrdinalIgnoreCase) -and
        [IO.Path]::GetFileName($fixturePath) -match '^scholar-upgrade-test-[a-f0-9]{32}$' -and
        (Test-Path -LiteralPath $fixturePath)) {
        Remove-Item -LiteralPath $fixturePath -Recurse
    }
}
