param(
    [ValidateSet("incremental", "full")]
    [string]$Mode = "incremental",

    [ValidateRange(1, 100000)]
    [int]$Limit = 100,

    [string]$ImporterUrl = "",

    [switch]$NoLogs
)

$ErrorActionPreference = "Stop"

function Read-DotEnvValue {
    param(
        [Parameter(Mandatory = $true)]
        [string]$Path,

        [Parameter(Mandatory = $true)]
        [string]$Name
    )

    if (-not (Test-Path -LiteralPath $Path)) {
        return $null
    }

    foreach ($line in Get-Content -LiteralPath $Path) {
        $trimmed = $line.Trim()
        if ($trimmed.Length -eq 0 -or $trimmed.StartsWith("#")) {
            continue
        }

        $pattern = '^\s*(?:export\s+)?' + [regex]::Escape($Name) + '\s*=\s*(?<value>.*)\s*$'
        $match = [regex]::Match($trimmed, $pattern)
        if (-not $match.Success) {
            continue
        }

        $value = $match.Groups["value"].Value.Trim()
        if (($value.StartsWith('"') -and $value.EndsWith('"')) -or ($value.StartsWith("'") -and $value.EndsWith("'"))) {
            $value = $value.Substring(1, $value.Length - 2)
        }

        return $value
    }

    return $null
}

$body = @{
    limit = $Limit
    mode = $Mode
} | ConvertTo-Json -Compress

if ([string]::IsNullOrWhiteSpace($ImporterUrl)) {
    # Use the container's own credentials without publishing the importer port.
    $client = @'
import os, sys, urllib.request
request = urllib.request.Request("http://127.0.0.1:8090/import", data=sys.stdin.buffer.read(),
    headers={"X-Import-Token": os.environ["IMPORT_TOKEN"], "Content-Type": "application/json"})
with urllib.request.urlopen(request) as response:
    print(response.read().decode("utf-8"))
'@
    $json = $body | docker compose exec -T telegram-importer python -c $client
    if ($LASTEXITCODE -ne 0) { throw "Telegram import failed." }
    $result = $json | ConvertFrom-Json
} else {
    $root = Split-Path -Parent $MyInvocation.MyCommand.Path
    $envPath = Join-Path $root ".env"
    $importToken = $env:IMPORT_TOKEN

    if ([string]::IsNullOrWhiteSpace($importToken)) {
        $importToken = Read-DotEnvValue -Path $envPath -Name "IMPORT_TOKEN"
    }

    if ([string]::IsNullOrWhiteSpace($importToken)) {
        throw "IMPORT_TOKEN was not found. Add it to .env or set the IMPORT_TOKEN environment variable."
    }

    $endpoint = "$($ImporterUrl.TrimEnd('/'))/import"
    Write-Host "Starting Telegram import: mode=$Mode limit=$Limit endpoint=$endpoint"

    $result = Invoke-RestMethod `
        -Method Post `
        -Uri $endpoint `
        -Headers @{ "X-Import-Token" = $importToken } `
        -ContentType "application/json" `
        -Body $body

}

$result | ConvertTo-Json -Depth 10

if (-not $NoLogs) {
    Write-Host ""
    Write-Host "Following telegram-importer logs. Press Ctrl+C to stop logs; import request has already been sent."
    docker compose logs -f telegram-importer
}
