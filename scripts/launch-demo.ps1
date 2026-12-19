param([ValidateSet('Setup', 'Start', 'Check')][string]$Mode = 'Start', [switch]$NoBrowser)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$saved = Join-Path $root '.local-data/demo-local/powershell.path'
$candidates = @((Join-Path $env:ProgramFiles 'PowerShell/7/pwsh.exe'))
$command = Get-Command pwsh.exe -ErrorAction SilentlyContinue
if ($command) { $candidates += $command.Source }
if (Test-Path -LiteralPath $saved) { $candidates += (Get-Content -LiteralPath $saved -Raw).Trim() }
$exe = $candidates | Where-Object { $_ -and (Test-Path -LiteralPath $_ -PathType Leaf) } | Select-Object -First 1
if (!$exe) {
    Write-Host 'PowerShell 7 was not found. Install it, then retry: https://aka.ms/powershell-release?tag=stable' -ForegroundColor Red
    exit 1
}
$arguments = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', (Join-Path $PSScriptRoot 'demo-local.ps1'), '-Mode', $Mode)
if ($NoBrowser) { $arguments += '-NoBrowser' }
& $exe @arguments
exit $LASTEXITCODE
