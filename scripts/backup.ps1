param(
    [string]$Destination,
    [ValidateRange(0,3650)][int]$RetentionDays = 0
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$python = Join-Path $root 'telegram-importer\.venv\Scripts\python.exe'
if (-not (Test-Path -LiteralPath $python)) { $python = 'python' }
$options = @('-B', (Join-Path $PSScriptRoot 'recovery.py'), 'backup', '--retention', $RetentionDays)
if ($Destination) { $options += @('--destination', $Destination) }
& $python @options
if ($LASTEXITCODE) { throw "Backup not completed (exit $LASTEXITCODE)." }
