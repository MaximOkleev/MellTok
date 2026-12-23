$ErrorActionPreference = 'Stop'
$project = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path

Push-Location $project
try {
    Get-ChildItem -LiteralPath $PSScriptRoot -Filter *.ps1 | ForEach-Object {
        $scriptTokens = $null
        $scriptIssues = $null
        [System.Management.Automation.Language.Parser]::ParseFile($_.FullName, [ref]$scriptTokens, [ref]$scriptIssues) | Out-Null
        if ($scriptIssues) { throw "PowerShell syntax errors in $($_.Name): $($scriptIssues.Message -join '; ')" }
    }
    docker compose config --quiet
    if ($LASTEXITCODE -ne 0) { throw "Docker Compose validation failed (exit code $LASTEXITCODE)." }
    Push-Location backend
    try {
        .\gradlew.bat test --no-daemon
        if ($LASTEXITCODE -ne 0) { throw "Backend tests failed (exit code $LASTEXITCODE)." }
    } finally { Pop-Location }
    Push-Location web
    try {
        npm test
        if ($LASTEXITCODE -ne 0) { throw "Web tests failed (exit code $LASTEXITCODE)." }
        npm run build
        if ($LASTEXITCODE -ne 0) { throw "Web build failed (exit code $LASTEXITCODE)." }
    } finally { Pop-Location }
    $python = if (Test-Path '.\telegram-importer\.venv\Scripts\python.exe') {
        '.\telegram-importer\.venv\Scripts\python.exe'
    } else { 'python' }
    & $python -B scripts/verify-images.py --build
    if ($LASTEXITCODE -ne 0) { throw "Image verification failed (exit code $LASTEXITCODE)." }
    Write-Host 'Verification completed.'
} finally {
    Pop-Location
}
