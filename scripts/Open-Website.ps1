param([switch]$NoBrowser)
$ErrorActionPreference = 'Stop'

# A .cmd launcher executes this file instead of opening the .ps1 association.
# Windows PowerShell can bootstrap the PowerShell 7 required by the project.
if ($PSVersionTable.PSVersion.Major -lt 7) {
    $scholarPwsh = (Get-Command pwsh.exe -ErrorAction SilentlyContinue).Source
    if (-not $scholarPwsh) {
        $scholarCandidate = Join-Path $env:ProgramFiles 'PowerShell\7\pwsh.exe'
        if (Test-Path -LiteralPath $scholarCandidate) { $scholarPwsh = $scholarCandidate }
    }
    if (-not $scholarPwsh) {
        $scholarPackages = Get-AppxPackage -Name 'OpenAI.CodexPrimaryRuntime*' -ErrorAction SilentlyContinue |
            Sort-Object Version -Descending
        foreach ($scholarPackage in $scholarPackages) {
            $scholarCandidate = Join-Path $scholarPackage.InstallLocation 'dependencies\native\powershell\pwsh.exe'
            if (Test-Path -LiteralPath $scholarCandidate) { $scholarPwsh = $scholarCandidate; break }
        }
    }
    if (-not $scholarPwsh) { throw 'PowerShell 7 is required. Install it, then run Open-Website.cmd again.' }
    $scholarRelaunch = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $PSCommandPath)
    if ($NoBrowser) { $scholarRelaunch += '-NoBrowser' }
    & $scholarPwsh @scholarRelaunch
    exit $LASTEXITCODE
}

try {
    & (Join-Path $PSScriptRoot 'Start-Project.ps1')
    $scholarPreviewOutput = @(& (Join-Path $PSScriptRoot 'Start-SharePreview.ps1'))
    $scholarPreviewOutput | Write-Output
    $scholarUrl = $scholarPreviewOutput | Where-Object { $_ -is [string] -and $_ -match '^https://\S+$' } |
        Select-Object -Last 1
    if (-not $scholarUrl) { throw 'The preview script did not return a verified website URL.' }
    if (-not $NoBrowser) { Start-Process -FilePath $scholarUrl }
} catch {
    Write-Error $_ -ErrorAction Continue
    exit 1
}
