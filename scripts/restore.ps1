param(
    [Parameter(Mandatory = $true)][string]$BackupDirectory,
    [string]$DatabaseDump,
    [string]$Sha256,
    [string]$Destination,
    [switch]$VerifyOnly,
    [switch]$TestAccount,
    [switch]$RebuildIndex
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$python = Join-Path $root 'telegram-importer\.venv\Scripts\python.exe'
if (-not (Test-Path -LiteralPath $python)) { $python = 'python' }
$options = @('-B', (Join-Path $PSScriptRoot 'recovery.py'), 'restore', $BackupDirectory)
if ($DatabaseDump) { $options += @('--dump', $DatabaseDump) }
if ($Sha256) { $options += @('--sha256', $Sha256) }
if ($Destination) { $options += @('--destination', $Destination) }
if ($VerifyOnly) { $options += '--verify-only' }
if ($TestAccount) { $options += '--test-account' }
if ($RebuildIndex) { $options += '--rebuild-index' }
& $python @options
if ($LASTEXITCODE) { throw "Restore not completed (exit $LASTEXITCODE)." }
