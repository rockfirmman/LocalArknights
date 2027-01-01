# 启动本地 HTTPS 请求改写代理（443 -> 本地服务端 10029）
$ErrorActionPreference = "Stop"
$dir = Split-Path -Parent $MyInvocation.MyCommand.Path
Push-Location $dir
try {
  node .\proxy.js
} finally {
  Pop-Location
}
