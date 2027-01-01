# Start LocalArknights server.
# NOTE: keep this file pure ASCII. Windows PowerShell 5.1 reads UTF-8 files
# without BOM as ANSI (GBK on zh-CN), which corrupts non-ASCII text and breaks parsing.
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$java = Join-Path $root ".tools\jdk21\bin\java.exe"
$tmp  = Join-Path $root ".tools\tmp"
$jar  = Join-Path $root "target\hypergryph-v0.6.6.0 Beta.jar"
$run  = Join-Path $root "LocalArknights_rootlocation"

if (-not (Test-Path $java)) { throw "JDK 21 not found: $java" }
if (-not (Test-Path $jar))  { throw "Jar not found: $jar (build first: .\mvnw.cmd -s .tools\settings.xml -DskipTests package)" }
New-Item -ItemType Directory -Force -Path $tmp | Out-Null

# Netty/JDK NIO creates a Selector pipe via a Windows AF_UNIX socket in %TEMP%,
# which fails on this machine (WSAEINVAL). Point both tmp dirs into the project.
chcp 65001 | Out-Null
Set-Location $run
$javaArgs = @(
    "-Dfile.encoding=UTF-8",
    "-Djdk.net.unixdomain.tmpdir=$tmp",
    "-Djava.io.tmpdir=$tmp",
    "-jar",
    $jar
)
& $java @javaArgs
