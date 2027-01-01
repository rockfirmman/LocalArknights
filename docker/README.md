# 本地运行环境（Docker Desktop + 项目内挂载）

## 目录说明

| 路径 | 说明 |
|------|------|
| `docker-compose.yml` | MySQL 8.0 服务定义（项目根目录） |
| `docker/mysql/data/` | **MySQL 数据盘**，绑定挂载到容器 `/var/lib/mysql`（数据文件 + `mysql-bin` binlog 日志都在这里），已加入 `.gitignore` |
| `docker/mysql/init/` | 首次初始化数据盘时执行的 SQL（建库 `arknights`、建用户 `ark`） |
| `docker/images/mysql-8.0.tar` | 已拉取的 `mysql:8.0` 镜像离线包（`docker save` 导出，已加入 `.gitignore`） |
| `.tools/jdk21/` | 便携 JDK 21（Temurin，项目内，已加入 `.gitignore`） |
| `.tools/tmp/` | 服务端 JVM 临时目录（NIO Selector 的 AF_UNIX 管道放这里，见下方说明） |
| `.tools/settings.xml` | Maven 阿里云镜像配置 |
| `run-server.ps1` | 一键启动服务端脚本（项目根目录） |

## 数据库连接（与 `LocalArknights_rootlocation/config.json` 一致）

- 主机 `127.0.0.1:3306`，库 `arknights`，用户 `ark`，密码 `Passwd`，root 密码 `RootPasswd123`
- 服务端启动时会自动建表（`account` / `mail` / `orders` / `autochess*` / `community` 等）
- `LocalArknights_rootlocation/config.json` 的 `server.url` / `server.ip` 已设为当前局域网地址 `192.168.0.101`（同 WiFi 设备访问 `http://192.168.0.101:10029/`；换网络/IP 后需同步修改并重启）

## 常用命令

启动 / 停止 MySQL（在项目根目录执行）：

```powershell
docker compose up -d
docker compose down
```

容器被删后重建、或换机器时，用项目内存放的镜像离线包恢复：

```powershell
docker load -i docker/images/mysql-8.0.tar
```

构建服务端（Maven wrapper + 项目内 JDK 21 + 阿里云镜像）：

```powershell
$env:JAVA_HOME = "E:\workspace\LocalArknights\.tools\jdk21"
.\mvnw.cmd -s .tools\settings.xml -DskipTests package
```

启动服务端：

```powershell
.\run-server.ps1
```

等价的手动命令（工作目录必须是 `LocalArknights_rootlocation`，程序从当前目录读取 `config.json` 与 `data/`）：

```powershell
Set-Location E:\workspace\LocalArknights\LocalArknights_rootlocation
chcp 65001
& E:\workspace\LocalArknights\.tools\jdk21\bin\java.exe -Dfile.encoding=UTF-8 `
  "-Djdk.net.unixdomain.tmpdir=E:\workspace\LocalArknights\.tools\tmp" `
  "-Djava.io.tmpdir=E:\workspace\LocalArknights\.tools\tmp" `
  -jar "E:\workspace\LocalArknights\target\hypergryph-v0.6.6.0 Beta.jar"
```

## 踩坑记录

1. **MySQL 忽略挂载的 `conf.d` 配置**：Windows 绑定挂载到容器内的文件权限是 0777，MySQL 视为 world-writable 并忽略。
   因此字符集 / binlog / 时区 / `max_allowed_packet` 等参数写在 `docker-compose.yml` 的 `command` 中。
2. **`lower_case_table_names`**：数据盘在 Windows 文件系统上，容器自动检测为 2（库表名大小写不敏感、按原名存储），与原 Windows 原生 MySQL 行为一致。
3. **JDK 17/21 在 Windows 上启动报 `Unable to establish loopback connection / Invalid argument: connect`**：
   本机 `%TEMP%`（`C:\Users\Administrator\AppData\Local\Temp`）下的 AF_UNIX 套接字 connect 会失败（WSAEINVAL），
   JDK NIO Selector 创建内部管道（`sun.nio.ch.PipeImpl`）时会自动在该目录建 AF_UNIX 套接字导致启动崩溃。
   通过 `-Djdk.net.unixdomain.tmpdir` 和 `-Djava.io.tmpdir` 指向项目内 `.tools/tmp` 即可解决（`run-server.ps1` 已内置）。
4. 服务端监听端口（见 `LocalArknights_rootlocation/config.json`）：HTTP `10029`、`36650`，卫戍协议 `6000/6001/6100/6101`。
