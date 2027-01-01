# MuMu 模拟器请求改写（客户端 -> 本地服务端）

把 CN Android 2.8.01 官方客户端在 MuMu 模拟器里产生的请求转到本机 LocalArknights 服务端（127.0.0.1:10029）。

## 链路

```
明日方舟(模拟器)
  ├─ 官方域名 ak-conf/as/ak-gs-gf.hypergryph.com :443
  │    hosts -> <宿主机局域网IP> :443  [proxy.js HTTPS 终止，保留 Host 头]
  │            -> http://127.0.0.1:10029 [本地服务端]
  └─ 拿到 /config/prod/b/network_config 后，gs/as/u8 等自动指向 http://<宿主机局域网IP>:10029
```

宿主机 IP 由脚本按默认路由网卡自动检测（当前 `192.168.0.103`），变化时会自动同步 `config.json`、模拟器 hosts 并热加载服务端，无需手工改。

## 文件

| 文件 | 说明 |
|------|------|
| `certs/ca.pem`、`certs/server.pem` | 本地 CA 与覆盖 `*.hypergryph.com` 等域名的服务器证书（已 gitignore） |
| `proxy.js` | HTTPS(443) 反向代理，保留原始 Host 头转发到 127.0.0.1:10029，日志写 `proxy.log`。2027-01-01 起：日志增加 `SNI <host>` 记录；对 `as.hypergryph.com/user/*` 的 JSON 响应做 HGSDK 信封包装（`{result,...}` → `{status,msg,data}`），使 2.8.01 客户端能完成手机号/密码登录 |
| `mumu-autofix.ps1` | **核心脚本**：单次 `-Once` 幂等修复 / 默认常驻守护。检测宿主机 IP→同步 config.json+热加载→拉起 443 代理→修正模拟器 hosts→补 APEX CA 挂载（+重启 zygote）。日志写 `autofix.log` |
| `install-autofix.ps1` | 注册/启动/卸载登录自启的计划任务 `LocalArknights-MuMu-Autofix`（守护常驻，管理员 PowerShell 执行） |
| `setup-emulator.ps1` | 兼容旧入口，等价于 `mumu-autofix.ps1 -Once` |
| `start-proxy.ps1` | 手工前台启动代理（守护起来后一般用不到） |
| `.tools/mumu/arknights-hg-2801.apk` | 官方 CN 2.8.01 安装包（来自官方下载跳转，已 gitignore） |

## 一次性安装（之后全自动）

```powershell
# 1. 本地 MySQL 与服务端已运行（docker compose up -d；.\run-server.ps1）
# 2. 管理员 PowerShell 中注册守护（只需执行一次）：
.\mumu-redirect\install-autofix.ps1
# 3. 之后正常开模拟器、开游戏即可
```

守护做了什么：

- 登录 Windows 后自动启动（计划任务，无窗口），每 5 秒巡检一次；
- 宿主机 DHCP 换 IP → 自动改 `config.json` 并调 `/gm/api/reload` 热加载，同时改写模拟器 `/system/etc/hosts`；
- 443 代理没在跑 → 自动重新拉起；
- **模拟器（或整个电脑）重启后 APEX 证书挂载丢失 → 自动重新 bind mount 并重启 zygote**，等 25 秒让应用生效；
- 平时无变化时静默，只写 `autofix.log`。想手动立即修一遍：`.\mumu-redirect\mumu-autofix.ps1 -Once`。
- 卸载：`.\mumu-redirect\install-autofix.ps1 -Uninstall`。

## 手工流程（守护未装时）

```powershell
.\mumu-redirect\start-proxy.ps1    # 启动 443 改写代理
.\mumu-redirect\setup-emulator.ps1 # 修复 hosts + CA 挂载（幂等，可反复执行）
```

`certs/` 里的证书如需重新生成，见 git 历史/openssl 命令（含 SAN `*.hypergryph.com,*.hycdn.cn,*.arknights.global,*.yo-star.com`）。

## 注意事项

- **模拟器重启后 APEX 证书挂载会丢失**，装好守护后无需处理；手工模式需重跑 `setup-emulator.ps1`。
- 模拟器已开启 MuMu 设置的 `root_permission=true`、`system_disk_readonly=false`。
- 资源包（15.79 GB）由客户端直连官方 CDN 下载，不经过本项目；服务端 `config.json` 的 `assets.enableRedirect` 已设为 `true`（改后通过 `/config/prod/office/refresh_config` 热加载）。
- 游戏内版本校验：`2.8.01` / resVersion `26-12-23-16-37-55-81331393`，与官方当前 Android 版一致。
- 国际服（Global）不在本方案内；国服客户端要求 Host 不含 `global`，代理保留原始 Host。
- MuMu adb 端口默认 `127.0.0.1:16384`（实例 0）；多开/换端口时给 `mumu-autofix.ps1` 传 `-AdbPort`（守护方式改计划任务参数即可）。
