# LocalArknights MuMu 自动修复 / 守护脚本
#
# 用法：
#   .\mumu-autofix.ps1 -Once    单次修复（幂等，手动执行或由 setup-emulator.ps1 调用）
#   .\mumu-autofix.ps1          常驻守护（由计划任务 LocalArknights-MuMu-Autofix 在登录时自动启动）
#
# 每轮轮询会做：
#   1. 按默认路由网卡检测宿主机当前局域网 IP；与 config.json 不一致时改写并调用 /gm/api/reload 热加载
#   2. 保证 443 改写代理（proxy.js）在监听
#   3. adb 连上模拟器且 Android 启动完成后：修正 /system/etc/hosts 指向当前 IP
#   4. 模拟器重启后 /apex 下的 CA 挂载会丢失：自动重新 bind mount 并重启 zygote 使应用生效
param(
  [switch]$Once,
  [int]$AdbPort = 16384,
  [string]$MuMuRoot = "E:\software\MuMu\MuMuPlayer",
  [int]$IntervalSec = 5
)
$ErrorActionPreference = "Continue"

$scriptDir   = Split-Path -Parent $MyInvocation.MyCommand.Path
$projectRoot = Split-Path -Parent $scriptDir
$configPath  = Join-Path $projectRoot "LocalArknights_rootlocation\config.json"
$caFile      = Join-Path $scriptDir "certs\ca.pem"
$logFile     = Join-Path $scriptDir "autofix.log"
$adb         = Join-Path $MuMuRoot "nx_device\15.0\shell\adb.exe"
$serial      = "127.0.0.1:$AdbPort"
$caHash      = "81fe1f33"
$domains     = @("ak-conf.hypergryph.com", "as.hypergryph.com", "ak-gs-gf.hypergryph.com", "ak-gs.hypergryph.com")

$script:needReload = $false
$script:emuState   = ""

function Log([string]$msg) {
  $line = (Get-Date -Format "yyyy-MM-dd HH:mm:ss") + " " + $msg
  try {
    if (Test-Path $logFile) {
      $fi = Get-Item $logFile
      if ($fi.Length -gt 524288) { Move-Item $logFile ($logFile + ".old") -Force }
    }
    Add-Content -Path $logFile -Value $line -Encoding UTF8
  } catch { }
  Write-Host $line
}

function Get-HostIp {
  try {
    $route = Get-NetRoute -DestinationPrefix "0.0.0.0/0" -ErrorAction Stop |
      Sort-Object { $_.RouteMetric + $_.InterfaceMetric } | Select-Object -First 1
    if (-not $route) { return $null }
    $addr = Get-NetIPAddress -InterfaceIndex $route.IfIndex -AddressFamily IPv4 -ErrorAction Stop |
      Where-Object { $_.IPAddress -notlike "169.254.*" -and $_.IPAddress -ne "127.0.0.1" } | Select-Object -First 1
    if ($addr) { return $addr.IPAddress }
  } catch { }
  return $null
}

function Test-PortListening([int]$port) {
  return [bool](Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1)
}

function Ensure-Proxy {
  if (Test-PortListening 443) { return }
  $node = $null
  foreach ($c in @("E:\software\nodeJs\node.exe")) { if (Test-Path $c) { $node = $c; break } }
  if (-not $node) {
    $cmd = Get-Command node -ErrorAction SilentlyContinue
    if ($cmd) { $node = $cmd.Source }
  }
  if (-not $node) { Log "ERR 找不到 node.exe，无法启动 443 代理"; return }
  Start-Process -FilePath $node -ArgumentList "proxy.js" -WorkingDirectory $scriptDir -WindowStyle Hidden
  for ($i = 0; $i -lt 12; $i++) {
    Start-Sleep -Milliseconds 500
    if (Test-PortListening 443) { Log "已启动 443 代理 (node proxy.js)"; return }
  }
  Log "ERR 443 代理启动后仍未监听"
}

function Sync-ServerConfig([string]$ip) {
  if (-not (Test-Path $configPath)) { Log "ERR 找不到 $configPath"; return }
  try {
    $txt = [System.IO.File]::ReadAllText($configPath, [System.Text.Encoding]::UTF8)
    $obj = $txt | ConvertFrom-Json
    $wantUrl = "http://$ip"
    $wantIp  = $ip
    $changed = $false
    if ([string]$obj.server.url -ne $wantUrl) {
      $txt = ([regex]'"url"\s*:\s*"http://[^"]*"').Replace($txt, '"url":"' + $wantUrl + '"', 1)
      $changed = $true
    }
    if ([string]$obj.server.ip -ne $wantIp) {
      $txt = ([regex]'"ip"\s*:\s*"[^"]*"').Replace($txt, '"ip":"' + $wantIp + '"', 1)
      $changed = $true
    }
    if ($changed) {
      # 校验改写结果确实是 server 块生效，再落盘
      $check = $txt | ConvertFrom-Json
      if ([string]$check.server.url -ne $wantUrl -or [string]$check.server.ip -ne $wantIp) {
        Log "ERR config.json 地址改写校验失败，已放弃写入"
        return
      }
      [System.IO.File]::WriteAllText($configPath, $txt, (New-Object System.Text.UTF8Encoding($false)))
      $script:needReload = $true
      Log "config.json 服务端地址已改写为 $ip"
    }
    if (-not $changed -and -not $script:needReload) { return }
    if ($script:needReload) {
      $port = [string]$obj.server.http
      if (-not $port) { $port = "10029" }
      $key = [string]$obj.server.GMKey
      try {
        $resp = Invoke-RestMethod -Uri ("http://127.0.0.1:$port/gm/api/reload") -Method Post -Headers @{ GMKey = $key } -TimeoutSec 20
        if ($resp.code -eq 200) {
          $script:needReload = $false
          Log "服务端配置热加载成功 (server url -> $wantUrl)"
        } else {
          Log ("ERR 热加载返回异常: " + ($resp | ConvertTo-Json -Compress))
        }
      } catch {
        Log "服务端暂不可用，热加载稍后重试: $($_.Exception.Message)"
      }
    }
  } catch {
    Log "ERR 同步 config.json 失败: $($_.Exception.Message)"
  }
}

function Set-EmuState([string]$s, [string]$msg) {
  if ($script:emuState -ne $s) {
    $script:emuState = $s
    if ($msg) { Log $msg }
  }
}

function Invoke-EmulatorPass([string]$ip) {
  if (-not (Test-Path $adb)) { return }
  & $adb connect $serial 2>$null | Out-Null
  $state = (& $adb -s $serial get-state 2>$null | Out-String).Trim()
  if ($state -ne "device") { Set-EmuState "offline" "未检测到模拟器（等待模拟器启动）"; return }   # 模拟器未运行
  $boot = (& $adb -s $serial shell getprop sys.boot_completed 2>$null | Out-String).Trim()
  if ($boot -ne "1") { Set-EmuState "booting" "模拟器启动中，等待 Android boot_completed"; return }   # Android 还在启动

  $idout = (& $adb -s $serial shell id 2>$null | Out-String)
  if ($idout -notmatch "uid=0") {
    & $adb -s $serial root 2>$null | Out-Null
    Start-Sleep -Seconds 2
    & $adb connect $serial 2>$null | Out-Null
    $idout = (& $adb -s $serial shell id 2>$null | Out-String)
    if ($idout -notmatch "uid=0") { Log "ERR adb root 失败"; return }
  }

  # 1) hosts：四个官方域名必须指向当前宿主机 IP
  $hosts = (& $adb -s $serial shell cat /system/etc/hosts 2>$null | Out-String)
  $missing = $false
  foreach ($d in $domains) {
    if ($hosts -notmatch ("(?m)^" + [regex]::Escape($ip) + "\s+" + [regex]::Escape($d) + "\s*$")) { $missing = $true }
  }
  if ($missing) {
    $cmds = "grep -vE 'hypergryph\.com' /system/etc/hosts > /data/local/tmp/hosts.new; " +
      (($domains | ForEach-Object { "echo '$ip $_' >> /data/local/tmp/hosts.new" }) -join "; ") +
      "; cat /data/local/tmp/hosts.new > /system/etc/hosts"
    & $adb -s $serial shell $cmds 2>$null | Out-Null
    Log "已重写模拟器 hosts，四个官方域名 -> $ip"
  }

  # 2) CA：Android 15 应用读的是 APEX 里的信任库，模拟器重启后 bind mount 会丢
  $caOk = (& $adb -s $serial shell "ls /apex/com.android.conscrypt/cacerts 2>/dev/null | grep $caHash" 2>$null | Out-String).Trim()
  if ($caOk -ne "$caHash.0") {
    Log "模拟器 CA 挂载缺失，开始重新挂载..."
    & $adb -s $serial push $caFile /data/local/tmp/ca.pem 2>$null | Out-Null
    $r = (& $adb -s $serial shell ("cp /data/local/tmp/ca.pem /system/etc/security/cacerts/$caHash.0 2>/dev/null; " +
      "chmod 644 /system/etc/security/cacerts/$caHash.0 2>/dev/null; " +
      "rm -rf /data/local/tmp/cacerts; cp -r /apex/com.android.conscrypt/cacerts /data/local/tmp/cacerts; " +
      "cp /data/local/tmp/ca.pem /data/local/tmp/cacerts/$caHash.0; chmod 644 /data/local/tmp/cacerts/$caHash.0; " +
      "mount --bind /data/local/tmp/cacerts /apex/com.android.conscrypt/cacerts; " +
      "ls /apex/com.android.conscrypt/cacerts | grep $caHash") 2>$null | Out-String)
    if ($r -notmatch [regex]::Escape("$caHash.0")) {
      Log "ERR CA 挂载失败: $($r.Trim())"
      return
    }
    Log "CA 已挂载，重启 zygote 使应用生效..."
    & $adb -s $serial shell "kill -9 `$(pidof zygote64)" 2>$null | Out-Null
    Start-Sleep -Seconds 25
    Set-EmuState "ready" "模拟器侧检查通过（hosts/CA 就绪）"
    return
  }
  Set-EmuState "ready" "模拟器侧检查通过（hosts/CA 就绪）"
}

function Invoke-Pass([hashtable]$ctx) {
  $ip = Get-HostIp
  if (-not $ip) {
    if ($ctx.State -ne "noip") { $ctx.State = "noip"; Log "ERR 无法检测宿主机局域网 IP" }
    return
  }
  Sync-ServerConfig $ip
  Ensure-Proxy
  Invoke-EmulatorPass $ip
  if ($ctx.State -ne $ip) {
    $ctx.State = $ip
    Log "守护运行中：宿主机 IP $ip（config/代理/hosts/CA 已对齐）"
  }
}

if ($Once) {
  Log "== 单次修复开始 =="
  Invoke-Pass @{ State = "" }
  Log "== 单次修复结束（详见上方输出/autofix.log） =="
  exit 0
}

# 常驻守护：单实例互斥
$mutex = New-Object System.Threading.Mutex($false, "Global\LocalArknightsMuMuAutofix")
if (-not $mutex.WaitOne(0)) {
  Log "已有守护实例在运行，本实例退出"
  exit 0
}
try {
  Log "== 守护启动 (PID $PID) =="
  $ctx = @{ State = "" }
  while ($true) {
    try { Invoke-Pass $ctx } catch { Log "ERR 轮询异常: $($_.Exception.Message)" }
    Start-Sleep -Seconds $IntervalSec
  }
} finally {
  try { $mutex.ReleaseMutex() } catch { }
}
