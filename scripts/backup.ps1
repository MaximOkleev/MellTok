param(
    [string]$Destination = (Join-Path $PSScriptRoot "..\backups\$(Get-Date -Format 'yyyyMMdd-HHmmss')")
)

$ErrorActionPreference = 'Stop'
$project = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$destinationPath = [System.IO.Path]::GetFullPath($Destination)
New-Item -ItemType Directory -Force -Path $destinationPath | Out-Null

Push-Location $project
try {
    docker compose exec -T postgres sh -c 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" --clean --if-exists' |
        Out-File -FilePath (Join-Path $destinationPath 'database.sql') -Encoding utf8

    tar -czf (Join-Path $destinationPath 'files.tar.gz') storage/videos telegram-importer/sessions telegram-importer/data
    Get-FileHash (Join-Path $destinationPath 'database.sql') -Algorithm SHA256 |
        Format-List | Out-File (Join-Path $destinationPath 'checksums.txt') -Encoding utf8
    Write-Host "Backup created: $destinationPath"
} finally {
    Pop-Location
}
