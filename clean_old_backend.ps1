Write-Host "Stopping containers..."
docker compose down

Write-Host "Removing old backend Kotlin sources..."
Remove-Item -Recurse -Force .\backend\src\main\kotlin -ErrorAction SilentlyContinue

Write-Host "Old backend Kotlin sources removed. Now unpack the clean archive over this folder, then run:"
Write-Host "docker compose build backend --no-cache --progress=plain"
Write-Host "docker compose up -d --build"
