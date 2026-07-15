$ErrorActionPreference = 'Stop'
$project = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path

Push-Location $project
try {
    docker compose config --quiet
    Push-Location backend
    try { .\gradlew.bat test --no-daemon } finally { Pop-Location }
    Push-Location web
    try { pnpm build } finally { Pop-Location }
    python -m py_compile telegram-importer\common.py telegram-importer\importer.py telegram-importer\server.py
    Write-Host 'Static verification completed.'
} finally {
    Pop-Location
}
