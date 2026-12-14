param([switch]$SkipNativeDownloads)
$ErrorActionPreference = 'Stop'
$scholarRoot = Split-Path -Parent $PSScriptRoot
Push-Location $scholarRoot
try {
    if (-not $SkipNativeDownloads) { & (Join-Path $PSScriptRoot 'Fetch-Runtime.ps1') }
    & (Join-Path $PSScriptRoot 'Build-Scala.ps1')
    Push-Location frontend
    try {
        npm ci --ignore-scripts --no-fund --no-audit --prefer-offline
        if ($LASTEXITCODE -ne 0) { throw 'Frontend dependency installation failed.' }
        npm run build
        if ($LASTEXITCODE -ne 0) { throw 'Frontend build failed.' }
    } finally { Pop-Location }
    Write-Output 'Setup complete. Run .\scripts\Start-Project.ps1'
} finally { Pop-Location }
