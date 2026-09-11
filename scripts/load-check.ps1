param(
    [string]$BaseUrl = 'http://localhost:8080',
    [string]$BearerToken = '',
    [string]$AdminToken = ''
)

$ErrorActionPreference = 'Stop'
$headers = if ($BearerToken) { @{ Authorization = "Bearer $BearerToken" } } else { @{} }
$checks = @(
    @{ Name = 'feed'; Url = "$BaseUrl/api/videos/feed?limit=20"; Headers = $headers },
    @{ Name = 'popular'; Url = "$BaseUrl/api/videos/popular?limit=20"; Headers = $headers },
    @{ Name = 'search'; Url = "$BaseUrl/api/videos/search?q=load&page=0&size=20&sort=views"; Headers = $headers }
)
if ($BearerToken) {
    $checks += @{ Name = 'recommended'; Url = "$BaseUrl/api/videos/recommended?limit=20"; Headers = $headers }
    $checks += @{ Name = 'history'; Url = "$BaseUrl/api/videos/history?limit=20"; Headers = $headers }
}
if ($AdminToken) {
    $checks += @{ Name = 'stats'; Url = "$BaseUrl/api/admin/stats"; Headers = @{ Authorization = "Bearer $AdminToken" } }
}

$checks | ForEach-Object {
    $elapsed = Measure-Command { Invoke-RestMethod -Uri $_.Url -Headers $_.Headers | Out-Null }
    [pscustomobject]@{ Endpoint = $_.Name; DurationMs = [math]::Round($elapsed.TotalMilliseconds, 1) }
} | Format-Table -AutoSize
