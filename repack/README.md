# 免 root 改包：让官方客户端信任本地 CA

目标：未 root 的三星平板（无法改 `/system/etc/hosts` 的宿主侧、无法安装系统 CA）上，让官方 CN 2.8.01 客户端接受 `mumu-redirect/certs/ca.pem` 签发的本地代理证书，从而通过 `proxy.js` 连到局域网里的 LocalArknights 服务端。

产物：`arknights-hg-2801-localca-signed.apk`（基于 `.tools/mumu/arknights-hg-2801.apk`，2,000,075,241 字节）。

## 为什么不能用更简单的方案

| 方案 | 结果 |
|------|------|
| 仅把 CA 装成“用户证书” | 失败：UnityWebRequest 用的 UnityTls（libunity.so 内嵌 mbedTLS）不读用户证书，日志 `Curl error 60 ... UnityTls error code: 7` |
| 仅改 `network_security_config.xml` 信任 user CA | 同样失败：UnityTls 不走 Android NSC |
| 直接二进制补丁 libunity.so 的校验函数 | 启动数秒后在 `libtprt.so`（反作弊）内 SIGSEGV，反作弊会校验 native 库 |
| **Java 层注入 JCA TrustManagerFactory Provider**（本方案） | 成功，不改任何 `.so`，`libtprt` 未拦截 |

## 改了什么

1. `res/xml/network_security_config.xml`
   - `base-config` 增加 `trust-anchors`：`system` + `user`（保留 `cleartextTrafficPermitted="true"`）。
2. 新增 `classes7.dex`（源码见 `CaInstaller.java`），并在 `com.u8.sdk.U8Application.attachBaseContext` 开头注入
   `invoke-static {}, Lcom/localtls/CaInstaller;->install()V`：
   - `install()` 先取得平台默认 `X509TrustManager` 作为委托对象，解析内置的本地 CA（`ca.pem` 的 DER，Base64 内嵌），再用 `Security.insertProviderAt(new LocalProvider(), 1)` 注册一个支持 `TrustManagerFactory.PKIX` / `X509` 的 Security Provider。
   - 返回的 `X509TrustManager`：
     - `getAcceptedIssuers()`：系统根证书 + 本地 CA。libunity 的 UnityTls 通过 JNI 调用 `TrustManagerFactory.getAcceptedIssuers()` 获取受信 CA 列表（`Cache` 内可见 `javax/net/ssl/TrustManagerFactory` 等字符串），因此拿到我们的 CA 后 mbedTLS 校验直接通过（UnityWebRequest 和 BestHTTP/SslStream 都走这条链）。
     - `checkServerTrusted()`：证书链由本地 CA 直接签发（`chain[0].verify(ca.publicKey)` 且 issuer == CA subject，含有效期检查）时直接放行，其余情况委托系统默认 TrustManager。okhttp 3.12.1 的 `Util.platformTrustManager()` 通过 JCA 拿到本 Provider 返回的管理器，因此 `as.hypergryph.com` 也走通。
3. 其它保持官方原样（未改任何 `lib/` 下 `.so`，未改 smali 业务代码）。apktool 重建后用 `zipalign -p 4` 对齐，`apksigner` 以 v2/v3 方案重签。

## 实测结果（MuMu Android 15，系统 CA 已移除）

移除系统 CA（`/apex/com.android.conscrypt/cacerts` 仅剩 145 个官方证书，不含 `81fe1f33.0`）后安装本 APK：

- 启动：`GET https://as.hypergryph.com/app/v1/config -> 200`、`GET https://as.hypergryph.com/general/v1/server_time -> 200`（okhttp/3.12.1）
- 版本检查：`GET https://ak-conf.hypergryph.com/config/prod/official/Android/version -> 200`（UnityWebRequest/libcurl+UnityTls）
- 资源更新：通过本地代理下载 15.79 GB 完整资源并进入标题页
- 登录：密码登录 `POST https://as.hypergryph.com/user/auth/v1/token_by_phone_password -> 200`、`u8/user/v1/getToken -> 200`
- 游戏服：`POST https://ak-gs-gf.hypergryph.com/account/login -> 200`、`POST https://ak-gs-gf.hypergryph.com/account/syncData -> 200`（BestHTTP），随后进入“取名字”界面（ID 10000001）

三条 TLS 栈（okhttp / UnityWebRequest / BestHTTP）全部通过，且未安装任何用户证书、未改系统信任库。

## 平板上使用

1. **先卸载平板上的官方明日方舟**（同包名不同签名，不卸载无法安装）。注意卸载会清空已下载的 ~15.8 GB 资源，重进后需要重新下载（首次进入选“完整资源”，下载走本地服务端 `assetbundle` 路由代理到官方 CDN）。
2. 安装 `arknights-hg-2801-localca-signed.apk`（`adb install -r repack\arknights-hg-2801-localca-signed.apk` 或拷到平板点击安装）。
   - 不需要 root。
   - 不需要在系统设置里安装任何 CA 证书（本方案不依赖用户证书；NSC 中的 `user` 信任项保留只是为了兼容）。
3. 平板无法改 `/system/etc/hosts`，需要用一个本地 VPN 的域名映射/私有 DNS 功能把以下 4 个域名解析到宿主机局域网 IP（当前 DHCP 为 `192.168.0.103`，以 `config.json`/`mumu-autofix.ps1` 检测结果为准）：
   - `ak-conf.hypergryph.com`
   - `as.hypergryph.com`
   - `ak-gs-gf.hypergryph.com`
   - `ak-gs.hypergryph.com`
   可用 Virtual Hosts / AdGuard / Clash Meta 等支持 hosts 改写或 DNS 重写的本地 VPN App（平板需与宿主机同一 Wi-Fi）。其余域名（如 `ak.hycdn.cn`）直连即可。
4. 确保宿主机 443 代理（`mumu-redirect/proxy.js`）在运行且防火墙允许局域网访问 443/10029。
   - 当前 `proxy.js` 额外做了两件事：在 `proxy.log` 记录 `SNI <host>` 便于排查；对 `as.hypergryph.com/user/*` 的 JSON 响应做 HGSDK 信封包装（把服务端旧的 `{result,...}` 包成 `{status,msg,data}`），否则新版客户端登录界面会报 `No value for status`。若后续服务端自身修复了登录响应格式，可去掉该包装。
5. 首次进入：同意用户协议 → 下载资源 → 标题页点“账号登录” → 用“密码登录”（手机号 + 密码）。本方案测试账号 `13900139000`（密码 `ArkNightsLoongling001`，服务端注册新号时写入的默认密码）或另注册新手机号；“获取验证码”在 `captcha=false` 时任意验证码可注册。

## 重新构建

工具都在 `.tools/`（已 gitignore）：

```powershell
# 解包（已解包在 .tools/apktool/out，里面有上面两处改动）
.tools\jdk21\bin\java.exe -Xmx4g -jar .tools\apktool\apktool.jar d -f -o .tools\apktool\out .tools\mumu\arknights-hg-2801.apk
# 编译 CaInstaller.java -> classes7.dex（javac --release 11 + d8，android.jar 为 platforms/android-35/android.jar）
# 重建 + 追加 classes7.dex + 对齐 + 签名
.tools\jdk21\bin\java.exe -Xmx4g -jar .tools\apktool\apktool.jar b -o .tools\apktool\repack-unsigned.apk .tools\apktool\out
# 用 zipfile 追加 classes7.dex 后：
.tools\android-sdk\build-tools\35.0.0\zipalign.exe -p -f 4 repack-aligned.apk repack-unsigned.apk
.tools\android-sdk\build-tools\35.0.0\apksigner.bat sign --ks .tools\apktool\localkey.jks --ks-key-alias localkey --ks-pass pass:Passwd123 --key-pass pass:Passwd123 --out repack-signed.apk repack-aligned.apk
```

签名密钥 `.tools/apktool/localkey.jks`（密码 `Passwd123`，RSA2048）。用同一密钥才能用 `adb install -r` 覆盖安装本改包的新版本并保留数据；换密钥必须卸载重装（丢本地资源）。


---

# 历史卡池 UI 恢复（v3 改包）

产物：`arknights-hg-2801-legacygacha-v3-signed.apk`（2,016,873,163 字节，基于 v2 改包继续叠加）。

## 问题与方案

客户端 2.8.01 的 `Bundles/hot_update_list.json` 里只有 15 个近期 `ui/gacha/*.ab`，历史卡池的界面资源（prefab、立绘等）早已从 CDN 当前版本下架。直接补文件和清单还不够：

- 客户端 `BundleManager` 查 bundle 信息只看 `Bundles/<manifestName>.idx`（`bce5e3eb57fef9d3d7cf4bb413231f8f.idx`），不查 `hot_update_list.json`，所以老卡池 bundle 会报 `Bundle info not found : ui/gacha/limited_70_0_1` 而不显示；
- `.idx` 是「128 字节签名头 + FlatBuffers」格式（`Torappu.DB.CrypticConverter_WithSign` / `FlatBufferSignedConverter`），每次加载都会用内置公钥校验 RSA 签名，改一个字节就抛 `SecurityException`，无法直接替换/重签。

v3 做了三件事：

1. **`LegacyGachaInstaller.java`（v3）**：沿用 v2 的「下载 213 个旧 `ui/gacha/*.ab` → 追加进 `hot_update_list.json` 与 `persistent_res_list.json`」；新增把 APK 内嵌的 `assets/legacy_gacha/index.idx` 写到 `Bundles/bce5e3eb57fef9d3d7cf4bb413231f8f.idx`，并同步更新两份清单里该索引条目的 `md5`/`totalSize`/`abSize`，清掉 `res_cache`。哨兵文件升级为 `v3 ...`，可从 v2 状态原地迁移。
2. **`index.idx` 的重建**（脚本见 `repack/idxpatch.py`）：解析原版 idx 的 FlatBuffers（根表两个向量：16103 条 bundle 记录 `{name, type, id, deps[]}` 与 204178 条 asset 记录 `{key, bundleIndex, assetName, path}`），保持原 128 字节签名头不变，追加 213 条旧卡池 bundle 记录（`ui/gacha/<pool>.ab`，依赖沿用当前版本同类卡池：普通池 `[shaders, cmgachapool, anon1, anon2]`，`limited_*` 多一个 `[uc]fxcommon`，具体下标取当前 idx 中的 3025/4419/12443/16084/16085）和对应的 213 条 asset 记录（`ui/gacha/<pool>` → `<pool>` → `dyn/ui/gacha/<pool>.prefab`），再按原格式重新序列化。
3. **`repack/lgshim/lgshim.c`（liblgshim.so，arm64）**：`U8Application.attachBaseContext` 里 `System.loadLibrary("lgshim")`。`JNI_OnLoad` 起后台线程等 `libil2cpp.so` 加载并完成初始化（约 3 秒）后，通过导出的 il2cpp API（`il2cpp_domain_get_assemblies` / `il2cpp_class_from_name` / `il2cpp_class_get_methods`）找到 `Torappu.DB.CrypticConverter_WithSign._CheckIfSignMatchOrThrow`，把它的方法体首指令 `mprotect` 成可写并改写为 `ret`（`0xD65F03C0`），从而跳过 idx 的签名校验（只改这 1 个方法，不动 `DecodeInternal` 等）。

编译 liblgshim.so（NDK r26d clang，ARM64）：

```powershell
.tools\ndk\android-ndk-r26d\toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android29-clang.cmd -shared -O2 -fPIC -o repack\lgshim\build\liblgshim.so repack\lgshim\lgshim.c -llog
```

APK 构建：把 `liblgshim.so` 放到 `.tools/apktool/out/lib/arm64-v8a/`，`index.idx` 放到 `.tools/apktool/out/assets/legacy_gacha/index.idx`，重编 `classes7.dex`（`javac --release 11` + `d8`），`apktool b` 后 zipfile 追加 `classes7.dex`，再 `zipalign -p -f 4` + `apksigner`（同 localkey.jks）。

## 实测（MuMu 测试设备 127.0.0.1:16416，账号 13800138000）

- 服务端 GM 时间设为 `1770681600`（2026-02-10 08:00）：寻访页完整显示限定寻访「劫尽古今」（`LIMITED_70_0_1`，望/赤刃明霄陈，含限定寻访角标/300 次兑换条）、`DOUBLE_69_0_3`（烛煌/伊内丝）、中坚寻访 `CLASSIC_DOUBLE_69_0_2`；
- 服务端时间 `1793491200`（2026-11-01）：显示将雪投火（当前）、`DOUBLE_78_0_2`（历史池，完整渲染）、中坚寻访、专属推荐；
- 2023 年时代更早的卡池（如 `LIMITED_44_0_1` 宿愿）：可加载并显示主视觉/干员立绘/名称，但部分依赖当版本共享包（`arts/[pack]cmgachapool` 等旧版）的按钮/图标会显示为白色占位块——旧 prefab 的跨 bundle 资源引用与当前版本共享包不匹配，属于已知限制。
- 客户端日志无 `Bundle info not found : ui/gacha/...`、无 `SecurityException`/`Failed to deserialize manifest`。
