# 注册/卸载 LocalArknights MuMu 自动修复守护（Windows 计划任务，登录时自启）
#
#   .\install-autofix.ps1            注册并立即启动守护（需要管理员 PowerShell）
#   .\install-autofix.ps1 -Uninstall 停止并移除计划任务
param(
  [switch]$Uninstall,
  [string]$TaskName = "LocalArknights-MuMu-Autofix"
)
$ErrorActionPreference = "Stop"

$principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
  throw "请以管理员身份运行 PowerShell 再执行本脚本（注册计划任务需要提权）"
}

if ($Uninstall) {
  Stop-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
  Unregister-ScheduledTask -TaskName $TaskName -Confirm:$false -ErrorAction SilentlyContinue
  Write-Host "已移除计划任务 $TaskName"
  exit 0
}

$script = Join-Path $PSScriptRoot "mumu-autofix.ps1"
if (-not (Test-Path $script)) { throw "找不到 $script" }

$action  = New-ScheduledTaskAction -Execute "powershell.exe" `
  -Argument "-NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File `"$script`""
$trigger = New-ScheduledTaskTrigger -AtLogOn
$settings = New-ScheduledTaskSettingsSet `
  -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries `
  -ExecutionTimeLimit ([TimeSpan]::Zero) `
  -MultipleInstances IgnoreNew `
  -StartWhenAvailable `
  -RestartCount 3 -RestartInterval (New-TimeSpan -Minutes 1)
$taskPrincipal = New-ScheduledTaskPrincipal -UserId "$env:USERDOMAIN\$env:USERNAME" -LogonType Interactive -RunLevel Highest

Register-ScheduledTask -TaskName $TaskName -Action $action -Trigger $trigger `
  -Settings $settings -Principal $taskPrincipal `
  -Description "MuMu 模拟器重启后自动补 CA 挂载/hosts，并保持 443 代理与宿主机 IP 同步" -Force | Out-Null

Start-ScheduledTask -TaskName $TaskName
Start-Sleep -Seconds 3
$st = (Get-ScheduledTask -TaskName $TaskName).State
Write-Host "已注册计划任务 $TaskName（登录时自启），当前状态: $st"
Write-Host "日志: $(Join-Path $PSScriptRoot 'autofix.log')"
