#Requires -Version 7.0
param([ValidateRange(1,65535)][int]$Port = 8000, [switch]$DeviceOnly)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$state = if ($env:SM_LAUNCHER_STATE) { $env:SM_LAUNCHER_STATE } else { Join-Path $root '.runtime' }
$keyPath = Join-Path $state 'catalogue.device'
if (-not (Test-Path -LiteralPath $keyPath)) {
    $random = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32)).ToLowerInvariant()
    $protected = ConvertTo-SecureString $random -AsPlainText -Force | ConvertFrom-SecureString
    $protected | Out-File -LiteralPath $keyPath -NoClobber -Encoding ascii
}
$key = Get-Content -LiteralPath $keyPath | ConvertTo-SecureString | ConvertFrom-SecureString -AsPlainText
if ($key -cnotmatch '^[0-9a-f]{64}$') { throw 'Invalid device identity.' }
if ($DeviceOnly) {
    return [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData([Text.Encoding]::ASCII.GetBytes($key))).ToLowerInvariant()
}
$key | & node (Join-Path $root 'frontend\scripts\save-catalogue.mjs') $Port $state
if ($LASTEXITCODE -ne 0) { throw 'Could not save the catalogue.' }
