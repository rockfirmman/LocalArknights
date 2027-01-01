import org.gradle.api.tasks.compile.JavaCompile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 仓库根目录（android/ 的上一级）
val repoRoot: File = rootProject.projectDir.parentFile
val sharedJavaDir = File(repoRoot, "src/main/java")
val sharedResourcesDir = File(repoRoot, "src/main/resources")
val rootLocationDir = File(repoRoot, "LocalArknights_rootlocation")

// 桌面专属文件（Tomcat 连接器配置在 Android 上由 Netty 实现替代）。
// AGP 的 AndroidSourceDirectorySet 不支持 exclude，这里用 Sync 生成一份过滤后的共享源码副本。
val sharedJavaFiltered = layout.buildDirectory.dir("generated/sharedJava").get().asFile
val syncSharedJava = tasks.register<Sync>("syncSharedJava") {
    from(sharedJavaDir) {
        exclude("com/hypergryph/arknights/http.java", "com/hypergryph/arknights/announce/AnnounceTomcatConfig.java")
    }
    into(sharedJavaFiltered)
}

android {
    namespace = "com.hypergryph.arknights.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.hypergryph.arknights.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.6.6.0-beta-android1"
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // 共享代码使用了 List.of / Map.of / String.isBlank 等 Java 9+ 库 API，靠脱糖在 Android 8–12（API 26–32）上可用
        isCoreLibraryDesugaringEnabled = true
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    sourceSets {
        getByName("main") {
            // 共享业务代码（桌面 Maven 工程同一份源码，已剔除桌面专属文件）+ Android 兼容层
            java.srcDirs("src/main/java", sharedJavaFiltered)
            kotlin.srcDirs("src/main/kotlin")
            assets.srcDirs(
                "src/main/assets",
                sharedResourcesDir,
                layout.buildDirectory.dir("generated/la_assets").get().asFile
            )
            res.srcDirs("src/main/res")
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            // 个人自用构建：沿用 debug 签名，保证 release 包也能直接安装
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    packaging {
        resources {
            excludes += listOf(
                "META-INF/INDEX.LIST",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
                "META-INF/*.kotlin_module",
                "META-INF/versions/**",
                // Netty 各 jar 各带一份版本清单；桌面端/epoll 原生库在 Android 上不用（走 NIO）
                "META-INF/io.netty.versions.properties",
                "META-INF/native/**"
            )
        }
    }

    lint {
        abortOnError = false
    }
}

dependencies {
    implementation("com.alibaba:fastjson:2.0.53")
    implementation("com.google.guava:guava:32.0.1-android")

    // Netty：卫戍协议房间服/对局服（共享代码已使用）+ HTTP 服务端（替代 Tomcat）
    implementation("io.netty:netty-common:4.1.100.Final")
    implementation("io.netty:netty-buffer:4.1.100.Final")
    implementation("io.netty:netty-transport:4.1.100.Final")
    implementation("io.netty:netty-resolver:4.1.100.Final")
    implementation("io.netty:netty-codec:4.1.100.Final")
    implementation("io.netty:netty-handler:4.1.100.Final")
    implementation("io.netty:netty-codec-http:4.1.100.Final")

    // YoStar 注册验证码邮件（与桌面 pom 同版本）
    implementation("jakarta.mail:jakarta.mail-api:2.1.5")
    implementation("org.eclipse.angus:angus-mail:2.0.5")
    implementation("jakarta.activation:jakarta.activation-api:2.1.4")
    implementation("org.eclipse.angus:angus-activation:2.0.3")

    // 随 APK 分发的 SQLite（不依赖机型系统 SQLite 版本，且绕过 CursorWindow 2MB 单行限制）
    implementation("androidx.sqlite:sqlite-bundled:2.5.0")

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.4")
}

// 共享代码大量使用按参数名绑定的注解（@PathVariable / @RequestParam 无 value 时），需要保留参数名
tasks.withType<JavaCompile>().configureEach {
    dependsOn(syncSharedJava)
    options.compilerArgs.add("-parameters")
    options.encoding = "UTF-8"
}
tasks.matching { it.name.startsWith("compile") && it.name.endsWith("Kotlin") }.configureEach {
    dependsOn(syncSharedJava)
}

// ---------------------------------------------------------------------------
// 1) 把运行时数据（LocalArknights_rootlocation/data）打成 assets/data.zip，首次启动解压到应用私有目录
// ---------------------------------------------------------------------------
val bundleDataZip = tasks.register("bundleDataZip") {
    val srcDir = File(rootLocationDir, "data")
    val outDir = layout.buildDirectory.dir("generated/la_assets")
    inputs.dir(srcDir)
    outputs.file(outDir.map { it.file("data.zip") })
    doLast {
        require(srcDir.isDirectory) { "未找到运行时数据目录: $srcDir" }
        val out = outDir.get().file("data.zip").asFile
        out.parentFile.mkdirs()
        val tmp = File(out.parentFile, "data.zip.tmp")
        ZipOutputStream(tmp.outputStream().buffered(1 shl 16)).use { zos ->
            zos.setLevel(6)
            srcDir.walkTopDown().filter { it.isFile }.forEach { f ->
                val name = f.relativeTo(srcDir).invariantSeparatorsPath
                zos.putNextEntry(ZipEntry(name))
                f.inputStream().use { it.copyTo(zos, 1 shl 16) }
                zos.closeEntry()
            }
        }
        if (out.exists()) out.delete()
        tmp.renameTo(out)
    }
}

// ---------------------------------------------------------------------------
// 2) 扫描共享源码里的 Spring 注解，生成 components.txt（APK 内无类路径扫描，运行时按表实例化）
// ---------------------------------------------------------------------------
val generateComponentRegistry = tasks.register("generateComponentRegistry") {
    val outDir = layout.buildDirectory.dir("generated/la_assets")
    inputs.dir(sharedJavaDir)
    outputs.file(outDir.map { it.file("components.txt") })
    doLast {
        val annotationRe = Regex("@(RestControllerAdvice|RestController|Component|Configuration|Scheduled)\\b")
        val packageRe = Regex("(?m)^\\s*package\\s+([\\w.]+)\\s*;")
        val classRe = Regex("(?m)^public\\s+(?:final\\s+|abstract\\s+)?(?:class|interface|enum)\\s+(\\w+)")
        // 桌面专属 / 内含仅桌面使用的内部配置类
        val skipFiles = setOf("http.java", "AnnounceTomcatConfig.java", "ArknightsApplication.java")
        val found = sortedSetOf<String>()
        sharedJavaDir.walkTopDown()
            .filter { it.isFile && it.extension == "java" && it.name !in skipFiles }
            .forEach { f ->
                val text = f.readText(Charsets.UTF_8)
                if (!annotationRe.containsMatchIn(text)) return@forEach
                val pkg = packageRe.find(text)?.groupValues?.get(1) ?: return@forEach
                val cls = classRe.find(text)?.groupValues?.get(1) ?: f.nameWithoutExtension
                found.add("$pkg.$cls")
            }
        val out = outDir.get().file("components.txt").asFile
        out.parentFile.mkdirs()
        out.writeText(found.joinToString("\n") + "\n")
    }
}

tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }.configureEach {
    dependsOn(bundleDataZip, generateComponentRegistry)
}
tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(bundleDataZip, generateComponentRegistry)
}
