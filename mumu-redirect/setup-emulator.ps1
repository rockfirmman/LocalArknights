# 兼容旧入口：等价于 mumu-autofix.ps1 -Once
# （幂等修复：检测宿主机 IP -> 同步 config.json 并热加载 -> 拉起 443 代理 -> 修正模拟器 hosts -> 补 CA 挂载）
# 常驻自动守护请使用 install-autofix.ps1 注册计划任务。
param(
  [int]$AdbPort = 16384,
  [string]$MuMuRoot = "E:\software\MuMu\MuMuPlayer"
)
$ErrorActionPreference = "Stop"
& (Join-Path $PSScriptRoot "mumu-autofix.ps1") -Once -AdbPort $AdbPort -MuMuRoot $MuMuRoot
