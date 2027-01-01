package com.hypergryph.arknights.android

import android.content.Context
import com.alibaba.fastjson.JSON
import com.alibaba.fastjson.JSONObject
import com.alibaba.fastjson.parser.Feature
import com.alibaba.fastjson.serializer.SerializerFeature
import com.hypergryph.arknights.android.db.AndroidSqliteBackend
import com.hypergryph.arknights.compat.sql.SqliteBackend
import com.hypergryph.arknights.server.ServerPlatform
import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom
import java.util.zip.ZipInputStream

/**
 * Android 平台实现：
 *  - 工作目录 filesDir/arknights（config.json、data/、arknights.db）
 *  - 首次启动解压 assets/data.zip（约 317MB 解压后）并复制 default_config.json
 *  - 组件清单来自构建期生成的 assets/components.txt
 */
class AndroidServerPlatform(
    private val context: Context,
    private val statusSink: (String) -> Unit = {},
) : ServerPlatform {

    override fun workDir(): File = File(context.filesDir, "arknights")

    override fun prepare() {
        val work = workDir()
        if (!work.isDirectory) {
            work.mkdirs()
        }
        val dataDir = File(work, "data")
        val marker = File(dataDir, ".extracted_v1")
        if (!marker.isFile || !File(dataDir, "excel/character_table.json").isFile) {
            statusSink("首次启动：解压游戏数据（约 317MB，请耐心等待）...")
            extractDataZip(work)
            marker.writeText("ok")
        }
        val cfg = File(work, "config.json")
        if (!cfg.isFile) {
            context.assets.open("default_config.json").use { input ->
                cfg.outputStream().use { out -> input.copyTo(out) }
            }
        }
        ensureGmKey(cfg)
    }

    /**
     * 默认 config.json 的 server.GMKey 为空（桌面端默认禁用 GM 接口）。
     * 首次启动在设备上生成随机密钥并写回 config.json（主界面会显示），保证 GM 后台开箱可用且非空。
     */
    private fun ensureGmKey(cfgFile: File) {
        try {
            val cfg = JSON.parseObject(cfgFile.readText(Charsets.UTF_8), Feature.OrderedField) ?: return
            var server = cfg.getJSONObject("server")
            if (server == null) {
                server = JSONObject(true)
                cfg.put("server", server)
            }
            val existing = server.getString("GMKey")
            if (!existing.isNullOrEmpty()) {
                return
            }
            val bytes = ByteArray(8)
            SecureRandom().nextBytes(bytes)
            val key = bytes.joinToString("") { "%02x".format(it) }
            server.put("GMKey", key)
            cfgFile.writeText(
                JSON.toJSONString(cfg, SerializerFeature.PrettyFormat, SerializerFeature.WriteMapNullValue),
                Charsets.UTF_8
            )
        } catch (_: Throwable) {
            // 配置损坏时不阻断启动：GM 接口会保持禁用
        }
    }

    private fun extractDataZip(work: File) {
        val dataDir = File(work, "data")
        if (dataDir.exists()) {
            dataDir.deleteRecursively()
        }
        dataDir.mkdirs()
        var count = 0
        ZipInputStream(context.assets.open("data.zip").buffered(1 shl 16)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val target = File(dataDir, entry.name)
                // 防 zip 路径穿越
                val canonical = target.canonicalFile
                if (!canonical.path.startsWith(dataDir.canonicalFile.path + File.separator)) {
                    throw IllegalStateException("非法 zip 条目: ${entry.name}")
                }
                if (entry.isDirectory) {
                    canonical.mkdirs()
                } else {
                    canonical.parentFile?.mkdirs()
                    FileOutputStream(canonical).use { out -> zis.copyTo(out, 1 shl 16) }
                }
                zis.closeEntry()
                count++
                if (count % 50 == 0) {
                    statusSink("解压游戏数据... $count 个文件")
                }
            }
        }
    }

    override fun openSqlite(dbPath: String): SqliteBackend = AndroidSqliteBackend(dbPath)

    override fun componentClassNames(): List<String> {
        context.assets.open("components.txt").bufferedReader(Charsets.UTF_8).use { reader ->
            return reader.readLines().map { it.trim() }.filter { it.isNotEmpty() }
        }
    }

    override fun detectedLanIp(): String? = NetUtils.lanIpv4()

    override fun onStatus(message: String) {
        statusSink(message)
    }
}
