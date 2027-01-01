plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

// JVM 端集成验证：把「共享业务源码 + Android 兼容层（纯 Java 部分）」在桌面 JVM 上编译，
// 用 xerial sqlite-jdbc 充当 Android bundled SQLite 后端的等价物，拉起同一套 Netty HTTP 路由/容器，
// 端到端验证 SQL 方言改写、DAO、BeanPropertyRowMapper、路由/参数绑定与典型游戏接口。
val repoRoot: File = rootProject.projectDir.parentFile
val sharedJavaDir = File(repoRoot, "src/main/java")
val appJavaDir = File(rootProject.projectDir, "app/src/main/java")

dependencies {
    implementation("com.alibaba:fastjson:2.0.53")
    implementation("com.google.guava:guava:32.0.1-android")

    implementation("io.netty:netty-common:4.1.100.Final")
    implementation("io.netty:netty-buffer:4.1.100.Final")
    implementation("io.netty:netty-transport:4.1.100.Final")
    implementation("io.netty:netty-resolver:4.1.100.Final")
    implementation("io.netty:netty-codec:4.1.100.Final")
    implementation("io.netty:netty-handler:4.1.100.Final")
    implementation("io.netty:netty-codec-http:4.1.100.Final")

    implementation("jakarta.mail:jakarta.mail-api:2.1.5")
    implementation("org.eclipse.angus:angus-mail:2.0.5")
    implementation("jakarta.activation:jakarta.activation-api:2.1.4")
    implementation("org.eclipse.angus:angus-activation:2.0.3")

    implementation("org.xerial:sqlite-jdbc:3.46.1.3")
    implementation(kotlin("stdlib"))
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

sourceSets {
    main {
        java.srcDirs("src/main/java", sharedJavaDir, appJavaDir)
        resources.srcDirs("src/main/resources", File(repoRoot, "src/main/resources"))
        // 桌面专属文件（Android 端由 Netty/兼容层替代），与 :app 的 syncSharedJava 保持一致
        java.exclude("com/hypergryph/arknights/http.java")
        java.exclude("com/hypergryph/arknights/announce/AnnounceTomcatConfig.java")
    }
}

// :app 里的 src/main/java 包含桌面专属文件时也一并排除
tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.add("-parameters")
    options.encoding = "UTF-8"
}

val generateVerifyComponents = tasks.register("generateVerifyComponents") {
    val outDir = layout.buildDirectory.dir("generated/verify")
    inputs.dir(sharedJavaDir)
    outputs.file(outDir.map { it.file("components.txt") })
    doLast {
        val annotationRe = Regex("@(RestControllerAdvice|RestController|Component|Configuration|Scheduled)\\b")
        val packageRe = Regex("(?m)^\\s*package\\s+([\\w.]+)\\s*;")
        val classRe = Regex("(?m)^public\\s+(?:final\\s+|abstract\\s+)?(?:class|interface|enum)\\s+(\\w+)")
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

application {
    mainClass.set("com.hypergryph.arknights.verify.VerifyMain")
}

tasks.named<JavaExec>("run") {
    dependsOn(generateVerifyComponents)
    jvmArgs("-Xmx2g", "-Dfile.encoding=UTF-8")
    systemProperty("la.components", layout.buildDirectory.file("generated/verify/components.txt").get().asFile.absolutePath)
    systemProperty("la.rootlocation", File(repoRoot, "LocalArknights_rootlocation").absolutePath)
    systemProperty("la.workdir", layout.buildDirectory.dir("work").get().asFile.absolutePath)
    standardInput = System.`in`
}
