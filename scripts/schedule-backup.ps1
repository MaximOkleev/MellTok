param(
    [switch]$VerifyRestore,
    [switch]$StartOllama,
    [ValidateRange(1,3650)][int]$RetentionDays = 14,
    [ValidatePattern('^([01][0-9]|2[0-3]):[0-5][0-9]$')][string]$At = '03:15'
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$python = Join-Path $root 'telegram-importer\.venv\Scripts\python.exe'
if (-not (Test-Path -LiteralPath $python)) { $python = (Get-Command python.exe).Source }
$windowless = Join-Path (Split-Path -Parent $python) 'pythonw.exe'
if (Test-Path -LiteralPath $windowless) { $python = $windowless }
$scriptPath = Join-Path $PSScriptRoot 'maintenance.py'
$name = 'MellTok-Daily-Backup'
$arguments = '-B "{0}" --retention {1} --at {2}' -f $scriptPath,$RetentionDays,$At
if ($VerifyRestore) { $arguments += ' --verify-restore' }
if ($StartOllama) { $arguments += ' --start-ollama' }
$existing = Get-ScheduledTask -TaskName $name -ErrorAction SilentlyContinue
if ($existing -and -not $existing.Actions.Arguments.Contains($scriptPath) -and
    -not $existing.Actions.Arguments.Contains((Join-Path $PSScriptRoot 'recovery.py'))) {
    throw 'Task name already used by another installation.'
}
$action = New-ScheduledTaskAction -Execute $python -Argument $arguments -WorkingDirectory $root
$trigger = New-ScheduledTaskTrigger -Once -At (Get-Date).AddMinutes(1) -RepetitionInterval (New-TimeSpan -Minutes 5)
$settings = New-ScheduledTaskSettingsSet -StartWhenAvailable -MultipleInstances IgnoreNew `
    -ExecutionTimeLimit (New-TimeSpan -Hours 2)
$principal = New-ScheduledTaskPrincipal -UserId ([Security.Principal.WindowsIdentity]::GetCurrent().Name) `
    -LogonType Interactive -RunLevel Limited
Register-ScheduledTask -TaskName $name -Action $action -Trigger $trigger -Settings $settings `
    -Principal $principal -Description 'Local MellTok catalog, PostgreSQL and import journal' -Force | Out-Null
Get-ScheduledTaskInfo -TaskName $name | Select-Object TaskName,NextRunTime,LastTaskResult
