# ArknightsServer
这是一个明日方舟本地服务端,对应的客户端是CN 2.8.01 Windows|CN 2.8.01 Android|Global 37.7.41 Android,该服务端理论上支持多人游戏.本仓库不提供将数据代理到本地的方法,请自行解决 

---

## 本地运行指南（Windows + Docker Desktop，2026-12-31）

本机当前的运行方式：外部依赖（MySQL 8）用 Docker Desktop 拉起，数据盘和镜像都存在项目目录内；服务端用项目内便携 JDK 21 构建并运行。

### 1. 外部依赖：MySQL（Docker Desktop）

| 项目 | 值 |
|------|----|
| 镜像 | `mysql:8.0`（已通过 `docker pull mysql:8.0` 拉取，Docker Desktop 配了镜像加速） |
| 容器 | `localarknights-mysql`，端口 `3306:3306` |
| 数据库 / 用户 / 密码 | `arknights` / `ark` / `Passwd`（root 密码 `RootPasswd123`） |
| 数据盘 | [docker/mysql/data](docker/mysql/data) → 容器 `/var/lib/mysql`（数据文件 + `mysql-bin` binlog 全在项目内，已 gitignore） |
| 初始化脚本 | [docker/mysql/init/01-init.sql](docker/mysql/init/01-init.sql) → `/docker-entrypoint-initdb.d`（仅数据盘为空时执行：建库 `arknights`、建用户 `ark`） |
| 离线镜像包 | [docker/images/mysql-8.0.tar](docker/images/mysql-8.0.tar)（`docker save` 导出，镜像丢失时 `docker load -i` 恢复，已 gitignore） |
| 编排文件 | [docker-compose.yml](docker-compose.yml) |

在项目根目录执行：

```powershell
docker compose up -d        # 拉起 MySQL（首次会自动初始化数据盘）
docker compose ps           # 查看状态，应显示 healthy
docker compose down         # 停止（数据保留在 docker/mysql/data）
docker logs -f localarknights-mysql
```

如果镜像被删除或换机器，先导入项目内的离线镜像再启动：

```powershell
docker load -i docker/images/mysql-8.0.tar
docker compose up -d
```

说明：
- 字符集、`max_allowed_packet`、时区、binlog 等参数写在 `docker-compose.yml` 的 `command` 里，而不是 `conf.d`。原因是 Windows 绑定挂载到容器内的文件权限是 0777，MySQL 会把它当 world-writable 配置并忽略。
- `lower_case_table_names` 由宿主机文件系统自动检测为 2（库表名大小写不敏感、按原名存储），与原 Windows 原生 MySQL 行为一致。
- 服务端首次启动会自动建表（`account`、`mail`、`orders`、`autochess*`、`community` 等）。
- 容器内验证：`docker exec localarknights-mysql mysql -h127.0.0.1 -uark -pPasswd arknights -e "SHOW TABLES;"`

### 2. 服务端配置

程序运行时从**当前工作目录**读取 `config.json` 与 `data/`，所以运行目录是 [LocalArknights_rootlocation](LocalArknights_rootlocation)（根目录的 `config.json` 只是示例，不会被用到）。该目录下关键配置：

```json
"server": {
  "url": "http://192.168.0.101",
  "ip": "192.168.0.101",
  "http": 10029,
  "https": 36650
},
"database": {
  "host": "127.0.0.1",
  "port": 3306,
  "dbname": "arknights",
  "user": "ark",
  "password": "Passwd"
}
```

- `server.url` / `server.ip` 是给客户端用的地址：公告链接基于 `url`，卫戍协议的 `serverAddress` 用 `ip:6001`。换网络后要改成这台电脑当前的局域网 IP，改完重启服务端。
- 本机 WLAN 当前 IP 是 `192.168.0.101`，为 DHCP 分配；建议在路由器里给无线网卡做静态 IP 绑定，否则租约变化后需再改这里。
- 数据库凭据必须与 `docker-compose.yml` 里的 `MYSQL_DATABASE / MYSQL_USER / MYSQL_PASSWORD` 一致。

### 3. 构建与启动

工具链都在 `.tools/`（已 gitignore）：`jdk21`（Temurin 21 便携版）、`settings.xml`（阿里云 Maven 镜像）、`tmp`（服务端 JVM 临时目录）。

构建（项目根目录，首次会通过 Maven wrapper 下载 Maven 和依赖）：

```powershell
$env:JAVA_HOME = "E:\workspace\LocalArknights\.tools\jdk21"
.\mvnw.cmd -s .tools\settings.xml -DskipTests package
```

产物为 `target\hypergryph-v0.6.6.0 Beta.jar`（不会覆盖 `LocalArknights_rootlocation` 里 git 跟踪的旧 jar）。

启动：

```powershell
.\run-server.ps1
```

`run-server.ps1` 会切到 `LocalArknights_rootlocation` 目录并用项目内 JDK 21 启动新构建的 jar，内部等价于：

```powershell
java -Dfile.encoding=UTF-8 `
  "-Djdk.net.unixdomain.tmpdir=E:\workspace\LocalArknights\.tools\tmp" `
  "-Djava.io.tmpdir=E:\workspace\LocalArknights\.tools\tmp" `
  -jar "E:\workspace\LocalArknights\target\hypergryph-v0.6.6.0 Beta.jar"
```

监听端口：HTTP `10029`、`36650`，卫戍协议房间/战斗 `6000`、`6001`、`6100`、`6101`。

启动成功日志（`LocalArknights_rootlocation/logs/run-docker-mysql-2026-12-31.log`）应包含：
`数据库版本 8.0.46`、`启动完成!`。

### 4. 访问

- 本机：`http://127.0.0.1:10029/`
- 同一 WiFi 下的其他设备：`http://192.168.0.101:10029/`（服务端绑定在 `0.0.0.0`，当前 WLAN 是专用网络且专用配置档防火墙关闭，无需额外放行；要求路由器未开启 AP 隔离/访客网络隔离）
- 如果网络被 Windows 识别为“公用网络”，公用配置档防火墙是开启的，并会为该 java.exe 记录入站阻止规则，此时需要（管理员 PowerShell）：

```powershell
Get-NetFirewallRule -Direction Inbound -Action Block |
  Where-Object { $_.DisplayName -eq 'OpenJDK Platform binary' } | Remove-NetFirewallRule
New-NetFirewallRule -DisplayName 'LocalArknights Server' -Direction Inbound -Protocol TCP `
  -LocalPort 10029,36650,6000,6001,6100,6101 -Action Allow -Profile Private,Public
```

### 5. 已知问题

- **JDK 17/21 启动报 `Unable to establish loopback connection` / `Invalid argument: connect`**：本机 `%TEMP%` 目录下的 Windows AF_UNIX 套接字连接返回 WSAEINVAL，JDK NIO Selector 建内部管道时会用到它导致崩溃。用 `-Djdk.net.unixdomain.tmpdir` 和 `-Djava.io.tmpdir` 指到项目内 `.tools\tmp` 即可（`run-server.ps1` 已内置）。
- **`mvnw package` 报 `Unable to rename 'target\...jar' to '...jar.original'`**：桌面服务端正从该 jar 运行时文件被占用，先停止服务端再构建（或参考下方 Android 文档里的隔离构建办法）。
- 更多细节见 [docker/README.md](docker/README.md)。

---

## Android 服务端版（APK，2026-12-31）

除了桌面端，本仓库新增了 **Android 服务端实现**（`android/` Gradle 工程）：把整个服务端打进 APK 直接在手机上跑，界面一键启停并作为前台服务常驻，**数据库由 MySQL 换成随 APK 分发的 SQLite**，不需要电脑和 Docker。

- 架构：Kotlin 壳（界面/前台服务/平台适配）+ **原样复用 `src/main/java` 的全部业务源码**（72 个控制器、11 个 DAO、卫戍房间服/对局服）+ `android/app/src/main/java` 下的兼容层（Netty HTTP + MiniSpring 路由/参数绑定/异常处理/定时任务 + Spring/Servlet/Log4j 精简 shim + SQLite JdbcTemplate 与 MySQL→SQLite 方言改写）。共享源码只把 `ArknightsApplication.main` 拆出一个 `bootCommon()` 并删了 2 条无用 import，桌面端行为不变。
- 验证：`android\gradlew.bat :jvmverify:run` 在桌面 JVM 上用同一份共享代码/兼容层/SQLite 方言拉起真实服务，**120 项检查全部通过**（注册/登录/建号/GM/兜底路由 + 全部 DAO 的 SQL 往返 + 6MB 存档 JSON）；APK 已构建、签名与包内容检查通过，但**未在真机/模拟器安装实测**（本机无设备）。
- 产物：`android\app\build\outputs\apk\release\app-release.apk`（约 133 MB，debug 签名可直接装）、`...\debug\app-debug.apk`。
- 构建（PowerShell）：
  ```powershell
  $env:JAVA_HOME = "E:\workspace\LocalArknights\.tools\jdk21"
  $env:JDK_JAVA_OPTIONS = "-Djdk.net.unixdomain.tmpdir=E:\workspace\LocalArknights\.tools\tmp"
  cd android
  .\gradlew.bat :jvmverify:run          # 端到端验证
  .\gradlew.bat :app:assembleRelease    # 打 release APK
  ```
- 使用：安装后打开 App 点「启动」，首次会解压 317 MB 游戏数据并加载数据表（常驻内存约 310 MB，建议 6 GB+ 内存）；界面显示局域网 IP、端口（10029 / 36650 / 卫戍 6001·6101·6000·6100）、GM 后台地址与自动生成的 GM 密钥（`config.json` 的 `server.GMKey`）。存档在应用私有目录 `files/arknights/arknights.db`。客户端域名重定向方式与桌面端相同（APK 只是同协议服务端）。
- 详细架构、配置、SQL 方言改写清单、限制与未验证项见 **[android/README.md](android/README.md)**。

---

## 客户端改包（免 root 信任本地 CA，2027-01-01）

为了让未 root 的平板/手机也能通过 `mumu-redirect/proxy.js` 连接局域网服务端（设备无法改 `/system/etc/hosts`，也无法安装系统 CA），基于官方 CN 2.8.01 安装包（`.tools/mumu/arknights-hg-2801.apk`）制作了改包 APK，**不修改任何 `.so` 原生库**（实测直接补丁 `libunity.so` 会触发 `libtprt.so` 反作弊完整性校验并在启动数秒后崩溃）。

改包内容：
1. `res/xml/network_security_config.xml`：`base-config` 的 `trust-anchors` 增加 `system` + `user`（保留 `cleartextTrafficPermitted="true"`），让 Java/Conscrypt 层可信任用户 CA。
2. 新增 `classes7.dex`（源码 [repack/CaInstaller.java](repack/CaInstaller.java)），并在 `com.u8.sdk.U8Application.attachBaseContext` 开头注入调用 `Lcom/localtls/CaInstaller;->install()V`：
   - 在应用进程启动时通过 `Security.insertProviderAt(..., 1)` 注册 JCA `TrustManagerFactory`（`PKIX`/`X509`）Provider；
   - `getAcceptedIssuers()` 返回「系统根证书 + 内嵌的本地 CA（`mumu-redirect/certs/ca.pem` 的 DER）」，libunity 的 UnityTls 通过 JNI 调 Java `TrustManagerFactory` 取受信 CA 列表，因此 UnityWebRequest 和 BestHTTP 的证书校验通过；
   - `checkServerTrusted()` 对由本地 CA 直接签发的证书链（含有效期校验）直接放行，其余情况委托系统默认 TrustManager，okhttp 3.12.1 通过 `Util.platformTrustManager()` 拿到该管理器，`as.hypergryph.com` 也通过。
3. 没有改动 `lib/` 下任何原生库和 Java 业务代码；用 apktool 重建后 `zipalign -p 4` 对齐，`apksigner` 以 v2/v3 方案重签（密钥 `.tools/apktool/localkey.jks`，密码 `Passwd123`，仅本地、已 gitignore）。同密钥可 `adb install -r` 覆盖升级并保留应用数据，换密钥必须卸载重装。

验证结果（MuMu Android 15，已从 `/apex/com.android.conscrypt/cacerts` 移除本地 CA，仅剩 145 个官方证书，且未安装任何用户证书）：
- okhttp：`as.hypergryph.com/app/v1/config`、`/general/v1/server_time`、`/user/auth/v1/token_by_phone_password`、`/u8/user/v1/getToken` 均 200；
- UnityWebRequest：`ak-conf.hypergryph.com/config/prod/official/Android/version` 200，并通过代理下载完成 15.79 GB 完整资源；
- BestHTTP：`ak-gs-gf.hypergryph.com/account/login`、`/account/syncData` 均 200，登录进入游戏取名界面。

产物与说明：
- 改包 APK：[repack/arknights-hg-2801-localca-signed.apk](repack/arknights-hg-2801-localca-signed.apk)（约 2.0 GB）；
- 详细说明（原理、对照实验、平板安装步骤、重建命令）：**[repack/README.md](repack/README.md)**；
- 客户端重定向与 443 代理：[mumu-redirect/README.md](mumu-redirect/README.md)。其中 `proxy.js` 增加了 `SNI` 日志，并对 `as.hypergryph.com/user/*` 的 JSON 响应做 HGSDK 信封包装（`{result,...}` → `{status,msg,data}`），否则 2.8.01 客户端登录界面会报 `No value for status`。

平板/手机使用要点：先卸载官方明日方舟（同包名不同签名），再安装改包 APK；不需要 root，也不需要安装用户证书；设备端需用本地 VPN 类工具（Virtual Hosts / AdGuard / Clash Meta 等）把 `ak-conf.hypergryph.com`、`as.hypergryph.com`、`ak-gs-gf.hypergryph.com`、`ak-gs.hypergryph.com` 解析到宿主机当前局域网 IP（当前 `192.168.0.103`，以 `config.json` 为准）。

### 历史卡池 UI 恢复（v2/v3 改包，2027-01-01）

官方 2.8.01 客户端只带 15 个近期 `ui/gacha/*.ab`，历史卡池界面资源已从 CDN 下架。v2/v3 改包在原有 CA 改包基础上继续叠加，把历史上架的 213 个卡池（`ui/gacha/norm_* / double_* / single_* / limited_* / linkage_* / attain_* / classic_attain_*`）从各旧 resVersion 官方 CDN 拉回并让客户端真正加载显示：

1. **`LegacyGachaInstaller.java`（v2/v3）**：首次启动后台下载并 md5 校验 213 个旧 `.ab` 到 `Bundles/ui/gacha/`，追加进 `Bundles/hot_update_list.json` 与 `Bundles/persistent_res_list.json`（cid 排在 `abInfos`/`packInfos` 最大值之后，避免与 pack 冲突；漏登记 persistent 列表会导致客户端把旧文件当待下载而报「更新下载失败 错误号:205」）。
2. **重建资源索引 `.idx`**（`repack/idxpatch.py`）：客户端 `BundleManager` 查 bundle 信息只看 `Bundles/bce5e3eb57fef9d3d7cf4bb413231f8f.idx`（128 字节签名头 + FlatBuffers，bundle 16103 条 + asset 204178 条），不补索引会报 `Bundle info not found : ui/gacha/limited_70_0_1`。v3 在保留原签名头的前提下解析并重新序列化 FlatBuffers，为 213 个旧池追加 bundle 记录（`ui/gacha/<pool>.ab`，依赖沿用当前版本同类卡池）和 asset 记录（`ui/gacha/<pool>` → `dyn/ui/gacha/<pool>.prefab`）。
3. **跳过 idx 签名校验**（`repack/lgshim/lgshim.c` → `liblgshim.so`，`System.loadLibrary("lgshim")` 注入）：idx 每次加载都由 `Torappu.DB.CrypticConverter_WithSign._CheckIfSignMatchOrThrow` 验签，改动任意字节即抛 `SecurityException`。lgshim 等 libil2cpp 初始化后通过导出的 il2cpp API 定位该方法并仅将其方法体首指令改为 `ret`（不动 `DecodeInternal` 等其它方法），从而让重建版 idx 通过加载。

实测（MuMu 测试设备，账号 13800138000）：服务端时间 2026-02-10 时寻访页完整显示限定寻访「劫尽古今」（`LIMITED_70_0_1`，望/赤刃明霄陈，限定角标与 300 次兑换条）、`DOUBLE_69_0_3`、中坚寻访；2026-11-01 时 `DOUBLE_78_0_2` 等历史池完整渲染；客户端日志无 `Bundle info not found : ui/gacha/...` 与 `SecurityException`。已知限制：2023 年更早期的卡池可显示主视觉/干员/名称，但少量依赖当年共享包（旧 `arts/[pack]cmgachapool` 等）的按钮图标呈白色占位块。

产物：[repack/arknights-hg-2801-legacygacha-v3-signed.apk](repack/arknights-hg-2801-legacygacha-v3-signed.apk)；原理、格式逆向细节与重建步骤见 **[repack/README.md](repack/README.md)**。

---

# 本仓库使用AGPL v3.0 开源协议
Discord服务器:https://discord.gg/9MCwVqfJuH
## 集成战略不保证能正常游玩(这几天打肉鸽快打疯了,还是不能完善头痛,想整终末地结果被困死在SRSA了)
## 集成战略的得分曲线不保证与官方一致(误差大概在2.91%,不排除极端情况下的巨大误差请谅解)
## 集成战略地图生成逻辑不保证与官服完全一致
 ![卫戍协议战斗服务实拍](./images/autochess_helpBattle.png)
 ![卫戍协议战斗服务实拍](./images/autochess_ob.png)
## 支持客户端
|   设备  | 是否支持  |
|:-------:|:---:|
|  CN Windows | Support 支持|
|    CN Android   | Support 支持|
|    CN IOS   | Not Planned 未计划|
|    Global Android   | Support 支持|
|    Global Windows   | Not Support 暂不支持|
|    Global IOS   | Not Planned 未计划|

## 兼容版本
|   版本  | 是否支持  |
|:-------:|:---:|
|  CN 2.7.61 | Support 支持|
|  CN 2.7.81 | Support 支持|
|  CN 2.7.91 | Support 支持|

## 如何在外部修改密码和注册？
双击项目根目录的 `login.html` 在网页里完成

# 更新日志
请阅读[更新日志](./Update.md)

# 2.4.61老版本用户注意！
若您是从2.4.61版本的服务端迁移至2.8.01请注意，因新版用户数据文件与旧版有较大的差别，所以所有数据库中的用户数据需要清空！

## 如何部署本服务端?
请阅读[操作指南](./HowToSetUp.md)

## 配置文件
### 可更改
```
"server"： {
"url": //服务器BaseURL
"http": //服务启动端口
"enableServer": //是否允许玩家进入
"GMKey": //管理员密钥
},
"timer": //设置虚假时间
"pay": {
"cashDoubleCount": //源石充值是否翻倍
"time": //客户端询问次数(询问多少次后直接提示支付成功)
},
"database":{
"host": //MySQL主机地址
"port": //MySQL端口
"dbname": //数据库名
"user"://用户名
"password"://密码
},
"char": {
"disableEquipUlk": false //无条件解锁所有组件(只是不用完成任务)注意此操作不可逆
},
"gacha": {
"doubleUpCnt1": 150, //双UP池保底2
"doubleUpCnt2": 300, //双UP池保底2
"singleUpCnt": 150, //单UP池保底
"force6StarPercent": null //强制出6星概率(不受任何东西影响)
},
"yostar": {
"mailer": {
"enable": //是否启用国际版邮件发送
"account": "example@qq.com", //你的邮箱
"password": "", //密码/授权码
"smtp": "smtp.qq.com", //smtp服务器
"smtp_port": 465 //smtp服务器端口
}
}
"battle":{
"dropRate":1, //掉落倍数
"debug": //是否启动调试模式(战斗无论是否成功都是三星)
},
"campaign": {
"permanent": ["camp_01", "camp_02", "camp_03"], //剿灭作战永久开放关卡
"rotate": "camp_r_34", //当前开放的轮换关卡
"rGroup": "group_r_34", //GroupId
"tGroup": "group_tr_75",
 "tAllOpen": "group_tr_all_12"
},
"basement": {
"produceSpeed": 1000 //基建生产速率
},
"building": {
"tradingOrderBaseSeconds": 3600 // 贸易站获取订单时间
},
"rogue": {
"choiceChanceSuccess": 0.5 //肉鸽选项成功概率
"ignoreShopBossKill": false,
"enableAllChar": false, // 启用肉鸽全角色
"freeVehicle": true, //载具免费(不消耗)
"buyCharNoCostHope": false //招募干员不花希望 
"grantVehicle":{ //开局给予载具
"rogue_6": "rogue_6_scrap_M_08" // "肉鸽id": "载具id"
}
}
"announce": {
"localEnabled": true, //使用本地公告
"disableUpstream": false, //禁用从YJ拉公告·
"localFile": "data/announce_local/announcements.json", //本地文件位置
"publicBase": "{server}:{port}", //BaseURL
"ttl": { //ttl时间
"list": 60,
"detail": 300,
"meta": 300,
"html": 300,
"asset": 21600
}
}
```

## Web GM 管理终端

服务端内置了一个网页版 GM 控制台（`GmWeb.java` + `src/main/resources/gm/index.html`），不用再手拼 GM 接口的 URL。

- 访问地址：`http://127.0.0.1:<http端口>/gm`（默认 `10029`），局域网设备用 `http://<局域网IP>:<http端口>/gm`
- 登录密钥：`config.json` 里的 `server.GMKey`（服务端启动日志也会打印）
- 功能：
  - **总览**：服务器状态、开放中的卡池/活动数量、快捷发放（合成玉/至纯源石/龙门币/寻访凭证等）、最近操作记录
  - **账号与资源**：按 UID / 手机号 / 昵称搜索账号；发放任意资源（预设数量或自定义）、发放干员、发放道具（从 `item_table` 搜索）；查看已拥有干员并调整等级/精英化/潜能/技能/专精/信赖、解锁全部技能
  - **干员寻访**：搜索并浏览卡池、查看 UP 干员与可出干员统计、一键「跳到该期」（把服务器时间设到该卡池开放窗口内）、修改抽卡保底配置（单 UP / 双 UP 保底次数、强制六星率）
  - **活动日历**：搜索活动、查看开放状态、一键跳到活动开放时间
  - **系统工具**：服务器信息、自定义服务器时间 / 恢复真实时间、热重载配置与数据、公告管理入口
- 接口都在 `/gm/api/*` 下，沿用 `GMKey` 请求头鉴权；卡片操作修改干员时复用原有的 `/admin/charBuild/*`。

## 怎么启动/解决中文乱码问题
请使用java17以上(JDK25以下)的java版本在CMD或Powershell中运行,MySQL(8.0以上)请自行准备,不要忘记改config.json中的设置

1、首先运行 `chcp 65001`  
2、在项目根目录运行`hypergryph-0.5.0.0 Alpha.jar`
```bash
chcp 65001
java -jar "hypergryph-0.5.0.0 Alpha.jar"
```

## 已知问题

1. 肉鸽玩法  
2. stage.json不完善  
3. 可能有更多问题

## 如何注册?
## 新账户首次登陆点击 开始唤醒 时可能会在加载进度100%之后返回主界面，此时再次点击 开始唤醒 即可开始游戏
### 注册成功后 不会!!! 自动登录

在登录界面选择 `账号管理` ,再选择 `登录其他账号` 通过手机号+验证码登录(手机号为为11位随便填,验证码也是6位随便填),成功注册后进入手机号+密码登录界面,默认密码为ArkNightsLoongling001

## 进度
|   目标功能  | 进度  | 完成情况 | 备注 |
|:-------:|:---:|:----:|:---:|
|    战斗   | 已完成 | 已完成 | 可能有问题 |
|  基建   | 修复中 | 能用  | 还有问题但可用 |
|   剿灭作战  | OK | OK  | 可能有问题 |
|  生息演算   | 修复中 | 能玩  | V2(沙洲遗闻)不可玩 |
|  肉鸽   | 修复中 | 不保证能玩  | 抓数据中 |
|  卫戍协议   | 修复中 | 能玩  | 有BUG |
|  危机合约   | OK | OK  | 能玩 |

## 找朋友借了4个号，结果有2个纯新号(你们知道当实名认证窗口弹出来时的绝望吗)

---

## 修改汇总（2026-12-31 ~ 2027-01-01）

> 相对上一个提交 `88f0a6b` 的全部改动一览。运行时日志、MySQL 数据盘、APK 改包大产物等本机运行文件已加入 `.gitignore`，不随仓库提交。

### 1. 本地运行环境（Windows + Docker Desktop）
- 新增 `docker-compose.yml`、`docker/mysql/init/01-init.sql`、`docker/README.md`：MySQL 8.0 容器（`localarknights-mysql`），数据盘 / 初始化脚本 / 离线镜像全部放在项目内，参数（字符集、`max_allowed_packet`、binlog 等）通过 `command` 传入。
- 新增 `run-server.ps1`：用项目内便携 JDK 21 启动服务端（处理本机 `%TEMP%` AF_UNIX 套接字不可用问题，并把工作目录切到 `LocalArknights_rootlocation`）。
- 新增 `.gitignore` 规则：`.tools/`、Docker 数据盘与离线镜像、`mumu-redirect/certs/` 与运行日志、Android 构建目录、改包 APK / 日志归档等。
- README 新增「本地运行指南」。

### 2. Android 内嵌服务端（`android/`）
- 新增 Android Gradle 工程：Kotlin 壳（界面 / 前台服务 / 平台适配）+ Netty `MiniSpring` 兼容层 + SQLite 后端 + 77 个 Spring/Servlet/Log4j shim，直接复用桌面端全部业务源码在手机上运行服务端；`android/jvmverify/` 为桌面 JVM 端到端验证程序（不打包进 APK）。
- 共享源码最小改动：`ArknightsApplication.java` 抽出 `bootCommon()`，桌面端与 Android 端共用同一启动流程。
- 详见 `android/README.md`（APK 产物在 `android/app/build/`，不入库）。

### 3. Web GM 管理终端
- 新增 `GmWeb.java` + `src/main/resources/gm/index.html`：`/gm` 网页控制台，含总览、账号与资源、干员寻访、活动日历、系统工具；沿用 `GMKey` 鉴权，卡片操作复用 `/admin/charBuild/*`。详见 README「Web GM 管理终端」。

### 4. 客户端重定向与改包
- `mumu-redirect/`：MuMu 模拟器 443 反向代理 `proxy.js`（原始 Host 转发到 127.0.0.1:10029，新增 SNI 日志；对 `as.hypergryph.com/user/*` 响应做 HGSDK 信封包装 `{result,...}` → `{status,msg,data}`，解决 2.8.01 客户端登录报 `No value for status`）+ 常驻守护脚本（自动同步宿主机 IP / config.json / 模拟器 hosts / APEX CA 挂载，自动拉起代理）。
- `repack/`：官方 CN 2.8.01 安装包免 root 改包方案——Java 层注入 JCA `TrustManagerFactory` Provider 让客户端信任本地 CA（不改任何官方 `.so`，避开 `libtprt.so` 反作弊校验）；并叠加历史卡池 UI 恢复：`LegacyGachaInstaller.java`（v2 抓取 213 个旧 `ui/gacha/*.ab` 并登记清单，v3 写入重建版 `.idx` 并同步元数据）+ `idxpatch.py`（解析/重建 FlatBuffers 索引，追加 213 个旧池 bundle/asset 条目）+ `lgshim/lgshim.c`（`liblgshim.so` 通过 il2cpp API 将 `CrypticConverter_WithSign._CheckIfSignMatchOrThrow` 改为 `ret` 跳过 idx 签名校验）。改包产物 `*.apk` 不入库。详见 `repack/README.md`。

### 5. 服务端修复
- **新干员语音语种跟随账号全局设置**：`processArray.resolveNewCharVoiceLan()` 统一决策——优先取 `status.globalVoiceLan`，仅当干员在 `charword_table.voiceLangDict[charId].dict` 中确实有该语种时采用，否则回退 `charDefaultTypeDict`（无条目兜底 `JP`）。接入两处建干员逻辑：`gacha.java`（寻访 / 公开招募，原先写死 `"JP"`）与 `processArray.grantChar`（GM / 邮件 / 商店等发放，原先仅按干员表默认）。修复账号全局语音设为中文后新获得干员仍为日文配音的问题。
- `auth/u8.java`：`agreement_version` 兼容 `/user/auth/v1/agreement_version` 路由；协议页 URL 改为按 `config.json` 的 `{server}:{port}` 展开，局域网设备 / 模拟器也能打开。
- `game/charBuild.java`：清理无用 import。
- `LocalArknights_rootlocation/config.json`：本机局域网地址、固定服务器时间、`assets.enableRedirect` 等本地运行参数更新。

### 6. 运行数据变更（仅本机，不入库）
- 本地 MySQL 中某个本地账号的登录密码已重置（`account.password = md5(新密码 + 盐)` 的数据库操作，无代码改动，不涉及仓库内容）。
