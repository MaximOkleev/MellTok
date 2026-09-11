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
    python -m py_compile telegram-importer\common.py telegram-importer\importer.py telegram-importer\server.py telegram-importer\login.py telegram-importer\list_chats.py
    if ($LASTEXITCODE -ne 0) { throw "Importer syntax check failed (exit code $LASTEXITCODE)." }
    python -m unittest discover -s telegram-importer/tests -v
    if ($LASTEXITCODE -ne 0) { throw "Importer tests failed (exit code $LASTEXITCODE)." }
    Write-Host 'Static verification completed.'
} finally {
    Pop-Location
}
