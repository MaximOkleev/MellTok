$ErrorActionPreference = "Stop"

$version = "8.10.2"
$toolsDir = Join-Path $PSScriptRoot "tools"
$zipPath = Join-Path $toolsDir "gradle-$version-bin.zip"
$targetDir = Join-Path $toolsDir "gradle-$version"
$url = "https://services.gradle.org/distributions/gradle-$version-bin.zip"

New-Item -ItemType Directory -Force -Path $toolsDir | Out-Null

if (Test-Path $targetDir) {
    Write-Host "Gradle already exists: $targetDir"
    exit 0
}

Write-Host "Downloading Gradle $version..."
Invoke-WebRequest -Uri $url -OutFile $zipPath

Write-Host "Extracting..."
Expand-Archive -Path $zipPath -DestinationPath $toolsDir -Force

Write-Host "Done. Gradle path: $targetDir\bin\gradle.bat"
Write-Host "Example: cd backend; ..\tools\gradle-$version\bin\gradle.bat bootJar"
