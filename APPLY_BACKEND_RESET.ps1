$ErrorActionPreference = "Stop"

Write-Host "Stopping docker compose..."
docker compose down

if (Test-Path ".\backend") {
    Write-Host "Removing old backend..."
    Remove-Item -Recurse -Force ".\backend"
}

Write-Host "Copy the backend folder from this archive into D:\TgFeed, then run:"
Write-Host "docker compose build backend --no-cache --progress=plain"
Write-Host "docker compose up -d --build"
