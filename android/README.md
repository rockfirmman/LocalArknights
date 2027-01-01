# LocalArknights Android 服务端版（APK）

把本仓库的明日方舟本地服务端**整个搬到 Android 手机上运行**：手机自己就是服务端（监听 10029/36650 等端口，提供与桌面版完全相同的 HTTP 接口），
客户端（另一台手机 / 模拟器 / PC）把官方域名重定向到这台手机即可游玩。数据库由 MySQL 替换为**随 APK 分发的 SQLite**，不依赖任何外部服务。

- 包名：`com.hypergryph.arknights.android`　应用名：明日方舟本地服务端
- 版本：`0.6.6.0-beta-android1`　minSdk 26（Android 8.0），targetSdk 35
- 现有产物（本机构建）：
  - `android/app/build/outputs/apk/release/app-release.apk`（约 133 MB，推荐安装；使用 debug 签名，可直接安装）
  - `android/app/build/outputs/apk/debug/app-debug.apk`（约 258 MB，未优化的多 dex 调试包）

> 说明：APK 体积主要是随包携带的 `assets/data.zip`（130 MB，解压后 317 MB / 1206 个文件，即 `LocalArknights_rootlocation/data` 的全部游戏数据表）。

---

## 1. 为什么这样实现

| 问题 | 方案 |
|------|------|
| 用什么语言？ | **Kotlin 写 Android 壳**（界面/前台服务/平台适配），**Java 直接复用桌面端全部业务源码**（172 个文件、约 13 万行：72 个控制器、11 个 DAO、卫戍协议房间服/对局服等），不重写、不分叉 |
| 桌面端依赖 Spring Boot / Tomcat 怎么办？ | 新增 `android/app/src/main/java` 下的**兼容层**（共 89 个 Java 文件）：`minispring`（Netty HTTP 服务端 + 注解路由/参数绑定/异常处理/拦截器/定时任务）+ `compat`/`server`（SQLite 后端接口/方言改写/启动器/日志）+ 77 个极简 Spring/Servlet/Log4j shim；共享源码只做了两处极小改动（见 §6） |
| DB 怎么替换？ | `SqliteBackend` 接口 + `JdbcTemplate`/`BeanPropertyRowMapper` 的 SQLite 实现 + `SqliteDialectRewriter`（MySQL→SQLite 方言改写）；Android 端用 `androidx.sqlite:sqlite-bundled` 2.5.0（自带原生 SQLite，不依赖系统版本，直接读整块文本，**绕过 CursorWindow 2MB 单行限制**，数 MB 的账号存档 JSON 可整列读写） |

数据流：

```
客户端 ──HTTP 10029/36650──▶ Netty HTTP（android 兼容层）
                               └─ MiniSpring：按构建期生成的 components.txt（76 个 @RestController/@Component/@Scheduled）
                                  ├─ 共享控制器（src/main/java 原样编译）
                                  ├─ 共享 DAO ──▶ compat.sql.JdbcTemplate ──▶ SqliteBackend
                                  │                 ├─ Android：AndroidSqliteBackend（bundled SQLite，WAL）
                                  │                 └─ JVM 验证：DesktopSqliteBackend（xerial sqlite-jdbc）
                                  ├─ RoomServer / AutoChessBattleServer（共享代码里的 Netty 卫戍服，端口同桌面）
                                  └─ Reset（@Scheduled cron "0 0 4 * * ?"）
```

模块：

| 路径 | 作用 |
|------|------|
| `app/` | Android 应用：`AndroidManifest.xml`、Kotlin 壳（`MainActivity`/`ServerService`/`AndroidServerPlatform`/`db/AndroidSqliteBackend`/`NetUtils`/`LogBuffer`）、兼容层 `src/main/java`（`minispring`、`server`、`compat`、`org.springframework.*` 等 shim） |
| `jvmverify/` | JVM 端到端验证程序（不打包进 APK）：用同一份共享源码 + 兼容层 + xerial sqlite-jdbc 在桌面 JVM 上把服务拉起来，跑 120 项检查 |
| `gradle/wrapper/` + `gradlew(.bat)` | Gradle 8.11.1 Wrapper |

## 2. 构建

### 2.1 工具链（都已放在 `.tools/`，已 gitignore）

| 组件 | 位置 | 说明 |
|------|------|------|
| JDK 21 | `.tools/jdk21` | Temurin 21.0.13.1，Gradle 与 Android 编译都需要 |
| Gradle 8.11.1 | `.tools/gradle-8.11.1`（或 `android/gradlew.bat` 自动下载） | AGP 8.7.3、Kotlin 2.0.21；仓库在 `settings.gradle.kts` 配了阿里云镜像 |
| Android SDK | `.tools/android-sdk` | `platforms/android-35`、`build-tools/35.0.0`、`platform-tools` |
| `local.properties` | `android/local.properties`（不提交） | `sdk.dir=E:\\workspace\\LocalArknights\\.tools\\android-sdk`，换机器需自行创建（或设 `ANDROID_HOME`） |

### 2.2 命令（PowerShell，在 `android\` 目录）

```powershell
$env:JAVA_HOME = "E:\workspace\LocalArknights\.tools\jdk21"
# 本机 %TEMP% 的 Windows AF_UNIX 套接字不可用，JDK NIO Selector 会报 Unable to establish loopback connection，
# 需要把 unixdomain 临时目录指到项目内（见根 README「已知问题」；目录需已存在，没有就 mkdir）
$env:JDK_JAVA_OPTIONS = "-Djdk.net.unixdomain.tmpdir=E:\workspace\LocalArknights\.tools\tmp"

# 1) 端到端验证（桌面 JVM + 同一份共享代码/兼容层 + SQLite）
.\gradlew.bat :jvmverify:run

# 2) 打 APK（release 与 debug 均可直接安装）
.\gradlew.bat :app:assembleRelease
.\gradlew.bat :app:assembleDebug
```

构建期任务（`app/build.gradle.kts`）：

- `syncSharedJava`：把仓库根 `src/main/java` 同步到 `app/build/generated/sharedJava`，剔除桌面专属的 `http.java`（Tomcat 连接器）与 `announce/AnnounceTomcatConfig.java`（Tomcat connector 放宽字符）。
- `bundleDataZip`：把 `LocalArknights_rootlocation/data` 打成 `assets/data.zip`。
- `generateComponentRegistry`：扫描共享源码里的 `@RestController/@RestControllerAdvice/@Component/@Configuration/@Scheduled`，生成 `assets/components.txt`（APK 里没有类路径扫描，运行时按这张表实例化）。
- 所有 `JavaCompile` 带 `-parameters`（共享代码 400+ 处按参数名绑定的注解需要）。

### 2.3 验证程序 `:jvmverify:run`

`jvmverify` 用**与 APK 完全相同的**共享源码、兼容层、SqliteDialectRewriter、JdbcTemplate，仅把 SQLite 后端换成 xerial sqlite-jdbc，启动真实的 Netty HTTP + 卫戍端口，执行 `VerifyMain`：

- HTTP：`/gm` 页面与 GM 接口（GMKey 鉴权、JSON_UNQUOTE 搜索）、协议页兜底、`/building/**` 兜底、404 JSON、`/event`、CORS 预检、注册/重复注册/密码换 token/`/account/login`（含建号模板落库、uid 从 10000000 起、版本校验）。
- DAO（覆盖 11 个 DAO 的全部 SQL 语句与方言改写）：userDao（JSON 路径 `->`/`->>`、`SearchAssistCharList` 的 `-> ?` 条件位、smart 搜索、BeanPropertyRowMapper、setUserData/Assist/Friend/Mails/Ban）、mailDao、mailInstanceDao、orderIdDao、communityDao（ON CONFLICT upsert）、autochessRoomDao / autochessBattleDao / autochessInviteDao / autochessWaveDao（含 MySQL `DELETE ... JOIN` 改写、过期清理、快照/结算/重连查询）、visitDao、RogueRunDao。
- 6 MB 账号存档 JSON 写入/原样读回；`stopRunning()` 后端口关闭。

本机实测结果（2026-12-31）：**PASS=120 FAIL=0（ALL CHECKS PASSED）**。
未覆盖、需真机确认的部分：Kotlin 壳（`ServerService` 前台服务/通知、`MainActivity`、`AndroidServerPlatform` 首次解压、`NetUtils`、`AndroidSqliteBackend` 的 bundled SQLite 调用）只做了编译与打包装配验证，**没有在真机/模拟器上安装运行过**（本机没有设备/模拟器）。

## 3. 安装与使用

1. 安装：`adb install -r android\app\build\outputs\apk\release\app-release.apk`（或直接拷到手机点击安装；arm64-v8a / armeabi-v7a / x86_64 都带）。
2. 打开 App，点 **启动**（Android 13+ 会请求通知权限，用于前台服务常驻通知）。
   - 首次启动：解压 `data.zip` 到应用私有目录（317 MB，约十秒到数十秒）→ 打开 `arknights.db` 建表/导入 `autochessWave` → 加载数据表（约 112 MB JSON，常驻堆约 310 MB，几十秒）→ 监听端口。界面会实时显示进度和日志尾部。
   - 运行期间持有 `PARTIAL_WAKE_LOCK` + `WIFI_MODE_FULL_HIGH_PERF`，并从通知栏「停止」或 App 内「停止」结束服务。
3. 界面显示：本机局域网 IP、HTTP/HTTPS 端口、卫戍端口、内存占用（已用/堆上限）、**GM 密钥**、游戏 API 与 GM 地址、最近 400 行日志。
4. 配置（`config.json`）：位于应用私有目录 `/data/data/com.hypergryph.arknights.android/files/arknights/config.json`，首次启动从 `assets/default_config.json` 复制，之后每次启动会自动把 `server.ip` / `server.url` 更新为本机当前局域网 IP（把 `server.autoDetectIp` 设为 `false` 可关闭）。`server.GMKey` 若为空，首次启动会随机生成 16 位十六进制密钥并写回，同时显示在主界面（GM 页面 `http://<手机IP>:10029/gm` 需要填它）。
   - 修改配置：debug 包可用 `adb shell run-as com.hypergryph.arknights.android` 访问私有目录；release 包非 debuggable，需要 root 或重新打包改 `android/app/src/main/assets/default_config.json`。
5. 存储位置（应用私有目录 `files/arknights/`）：
   - `config.json`、`data/`（解压后的游戏数据，含 `.extracted_v1` 标记）、`tmp/`
   - `arknights.db`（+ WAL 的 `-wal`/`-shm`）：全部账号/存档/邮件/订单/卫戍/社区/肉鸽等数据。备份/迁移直接拷这三个文件（先停止服务）。
   - 卸载 App 会连同数据一起删除。

### 端口

| 端口 | 用途 |
|------|------|
| 10029 | 游戏 HTTP API + 公告/资源 + GM 后台（`/gm`） |
| 36650 | 桌面端配置里的“HTTPS”端口；桌面端 Spring Boot 未配置 SSL，所以两端都是**明文 HTTP**，Android 保持一致 |
| 6001 / 6101 | 卫戍协议房间服（`RoomServer`） |
| 6000 / 6100 | 卫戍协议对局服（`AutoChessBattleServer`） |

端口都来自 `config.json` 的 `server.http` / `server.https` / `server.autochess.*`。

### 客户端接入（与桌面版相同）

APK 只负责提供与桌面版一致的服务端接口；客户端仍需**把官方域名重定向到这台手机的局域网 IP:10029**。
本仓库的 [mumu-redirect](../mumu-redirect) 是 MuMu 模拟器（root）方案可作参考；安卓真机需要能信任本地 CA 的改包客户端或 VpnService 方案。
同一台手机既装服务端又装客户端也可以（重定向到 `127.0.0.1:10029`，前提是客户端允许明文/自定义 CA）。

## 4. MySQL → SQLite 的替换细节

- 桌面端 DAO 里的 SQL 字符串**原样保留**，在 `JdbcTemplate(SqliteBackend)` 里由 `SqliteDialectRewriter` 逐条改写后交给 SQLite：
  - DDL：去掉 `COMMENT` / `ENGINE=...` / `CHARACTER SET ...` / `COLLATE ...` / `ROW_FORMAT`；`AUTO_INCREMENT` 主键 → `INTEGER PRIMARY KEY AUTOINCREMENT`；`PRIMARY KEY USING BTREE (...)` → `PRIMARY KEY (...)`；`UNIQUE KEY x (...)` → `UNIQUE (...)`；`KEY x (...)` → 单独 `CREATE INDEX`；`json` → `TEXT`；`SET NAMES` / `SET FOREIGN_KEY_CHECKS` 跳过；`ALTER TABLE t AUTO_INCREMENT = N` → 写 `sqlite_sequence` 使下一个自增为 N（账号 uid 仍从 10000000 起）。
  - DML：`JSON_EXTRACT(x, path)` / `x -> path` / `x ->> path` → `json_extract(...)`（`->>` 再去掉 JSON 引号）；**WHERE 条件位**的 `x -> ?` 改写为 `json_extract(x, ?) IS NOT NULL`（实测 MySQL 中非 NULL 的 JSON 值（含空数组）为真，`{}` 为假）；`ON DUPLICATE KEY UPDATE` → `INSERT ... ON CONFLICT(主键) DO UPDATE SET`（主键来自 DDL，`VALUES(col)` → `excluded.col`）；`INSERT IGNORE` → `INSERT OR IGNORE`；`INSERT ... VALUE (` → `VALUES (`；`JSON_UNQUOTE(JSON_EXTRACT(...))` → `json_extract`；`DATE(FROM_UNIXTIME(x))` → `date(x, 'unixepoch', '+8 hours')`；`SHOW TABLES LIKE ?` → 查 `sqlite_master`；`NOW()` → `CURRENT_TIMESTAMP`；`SELECT VERSION()` → `sqlite_version()`；MySQL 的 `DELETE alias FROM tbl alias JOIN ...` 改写为 `DELETE FROM tbl WHERE rowid IN (SELECT alias.rowid FROM ...)`。
  - 其他 MySQL 专有函数（`JSON_CONTAINS`、`JSON_SET`、`JSON_REMOVE` 等）已由共享 DAO 改用 SQLite 兼容写法（这些 DAO 本身就是为双端写的）。
- 建表与种子数据完全复用共享代码：`ArknightsApplication.bootCommon()` 里按 `tableExists` 调 `insertTable()`（account/mail/orders/autochessRoom/autochessBattle/community/autochessWave）；`ensureTable()` 由各 DAO 懒创建（mail_instance、mail_survey、visitor_info、roguelike_run、autochessInvite 等）。
- 没有提供 MySQL → SQLite 数据迁移工具：Android 端从空库开始（新账号）。如需带走桌面端账号，可自行导出 `account` 等表为 SQLite 行。
- 并发：`JdbcTemplate` 对 SQLite 的读写串行加锁；SQLite 开了 WAL + `busy_timeout=5000`，单机少量客户端足够。

## 5. 桌面端与 Android 端的差异

- Spring Boot/Tomcat → Netty + MiniSpring：路由匹配规则（`{var}`/`{var:regex}`/`*`/`**` 优先级、精确匹配优先）、`@RequestBody`/`@RequestParam`/`@RequestHeader`/`@PathVariable` 绑定、`@RestControllerAdvice` 全局异常处理、`OncePerRequestFilter`/CORS 过滤器与 `HandlerInterceptor`、`@Scheduled` cron（6 段 Quartz）、`InitializingBean`/`DisposableBean` 生命周期、`ResponseEntity`/`Resource`（含 Range？不含——桌面端同样走 `ResponseEntity<Resource>` 整文件返回）、`ClassPathResource("gm/index.html")` 从 APK assets 读取 —— 均按共享代码实际用到的范围实现并在 120 项验证里覆盖。
- 桌面端 `console`（JLine 控制台命令 `/mail`、`addD` 等）在 Android 上**不可用**（共享 `console.java` 用空实现的 `SimpleTerminalConsole` 编译通过，不启动）。
- 桌面 `config.json` 的 `database` 节点在 Android 上被忽略；`server.captcha`、`server.GMKey` 等照常生效。App 使用内置 `default_config.json`（`server.ip/url=127.0.0.1`、`autoDetectIp=true`、`GMKey=""` 首次启动生成随机值）。
- 内存：`android:largeHeap="true"`（约 512 MB 堆），启动后常驻约 310 MB 用于数据表；建议 **6 GB 及以上内存**的手机，且不要在后台被系统回收（前台服务 + WakeLock 已尽量保活，部分厂商 ROM 仍需在设置里允许自启动/后台运行）。
- release 与 debug 包都用 Android debug 签名（个人自用，方便直接覆盖安装）；没有做代码混淆。

## 6. 对共享代码（仓库根 `src/main/java`）的改动

为了让桌面端与 Android 端共用同一份业务源码，只改了这些，且不改变桌面端行为：

| 文件 | 改动 |
|------|------|
| `ArknightsApplication.java` | `main()` 拆成“MySQL 版本检查 + `SpringApplication.run` + 控制台”与新的 `public static void bootCommon()`（从 `reloadServerConfig()` 到 `启动完成!`），桌面 `main` 与 Android `ServerBootstrap` 都调用 `bootCommon()` |
| `game/charBuild.java`、`game/gacha.java` | 删除两条未使用的桌面 AWT/JDBC 相关 `import`（`AreaAveragingScaleFilter`、`PseudoColumnUsage`），否则 Android javac 编译不过 |

桌面端回归：`mvnw.cmd -s .tools\settings.xml -DskipTests package` 编译/打包通过（2026-12-31）。
注意：如果桌面服务端正从 `target\hypergryph-v0.6.6.0 Beta.jar` 运行，Windows 会锁住该 jar，`spring-boot:repackage` 会报 `Unable to rename ... -> .original`；先停掉服务端再构建即可。

## 7. 已知限制 / 未验证项

- **未在真机或模拟器上实际安装运行**：本机没有 Android 设备/模拟器。已验证的部分：JVM 端到端 120 项全过；`:app:assembleDebug` / `:app:assembleRelease` 构建成功；APK 清单（权限、`largeHeap`、前台服务类型、minSdk 26/targetSdk 35）、debug 签名、debug 包 19 个 dex（release 包 2 个 dex）含全部共享类与 Kotlin 壳、`assets/{components.txt,data.zip,default_config.json,gm/index.html}` 与 `lib/{arm64-v8a,armeabi-v7a,x86_64}/libsqliteJni.so` 均已检查。
- Android 专属代码（前台服务/通知、UI、`AndroidSqliteBackend` 的 bundled SQLite 读写、首次解压、网卡 IP 探测）只通过编译；首次上真机若出现问题，优先看应用内日志尾部和 `logcat -s ArknightsServer`（应用未捕获异常会写到 `files/last_crash.txt`）。
- `data.zip` 解压与数据加载在低端机可能耗时 1–2 分钟；启动阶段请保持前台。
- 只支持与桌面端相同的客户端版本（CN 2.8.01 / Global 37.7.41，见根 README）。
- 构建期 `-Djdk.net.unixdomain.tmpdir` 的怪癖见根 README「已知问题」；Gradle 启动 JVM 与测试 JVM 都需要（`JDK_JAVA_OPTIONS` 环境变量一次覆盖所有子进程）。
