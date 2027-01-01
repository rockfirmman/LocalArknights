// LocalArknights Android 服务端版（独立构建，不影响根目录 Maven 桌面工程）
pluginManagement {
    repositories {
        maven { url = uri("https://maven.aliyun.com/repository/google") }
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven { url = uri("https://maven.aliyun.com/repository/google") }
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        google()
        mavenCentral()
    }
}

rootProject.name = "LocalArknightsAndroid"
include(":app")
// JVM 端集成验证（复用同一套共享源码 + 兼容层，用桌面 SQLite 后端跑通核心链路，不打进 APK）
include(":jvmverify")
