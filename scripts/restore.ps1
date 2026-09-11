param(
    [Parameter(Mandatory = $true)][string]$BackupDirectory,
    [switch]$ConfirmDataReplacement
)

$ErrorActionPreference = 'Stop'
if (-not $ConfirmDataReplacement) { throw 'Pass -ConfirmDataReplacement to acknowledge database replacement.' }
$project = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$backup = (Resolve-Path -LiteralPath $BackupDirectory).Path
$databaseDump = Join-Path $backup 'database.sql'
if (-not (Test-Path -LiteralPath $databaseDump)) { throw "Missing $databaseDump" }

$archive = Join-Path $backup 'files.tar.gz'
if (-not (Test-Path -LiteralPath $archive)) { throw "Missing $archive" }

Push-Location $project
try {
    Get-Content -LiteralPath $databaseDump -Raw | docker compose exec -T postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
    if ($LASTEXITCODE -ne 0) { throw "Database restore failed (exit code $LASTEXITCODE)." }
    if (Test-Path -LiteralPath $archive) {
        tar -xzf $archive -C $project
        if ($LASTEXITCODE -ne 0) { throw "File restore failed (exit code $LASTEXITCODE)." }
    }
    docker compose restart backend telegram-importer
    if ($LASTEXITCODE -ne 0) { throw "Service restart failed (exit code $LASTEXITCODE)." }
    Write-Host 'Restore completed. Check /actuator/health and the System tab.'
} finally {
    Pop-Location
}
