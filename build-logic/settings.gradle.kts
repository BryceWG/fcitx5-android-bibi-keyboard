pluginManagement {
    repositories {
        if (System.getenv("CI") != null) {
            // GitHub Actions: official Google repo first; GCS Maven Central mirror
            // and Aliyun plugin mirror to avoid Maven Central 429 rate limits.
            google()
            maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
            maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
            gradlePluginPortal()
            mavenCentral()
        } else {
            // Local development: Aliyun mirrors first because Maven Central is 403 here.
            maven { url = uri("https://maven.aliyun.com/repository/public") }
            maven { url = uri("https://maven.aliyun.com/repository/google") }
            maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
            gradlePluginPortal()
            google()
            mavenCentral()
        }
    }
}

dependencyResolutionManagement {
    @Suppress("UnstableApiUsage")
    repositories {
        if (System.getenv("CI") != null) {
            google()
            maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
            maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
            mavenCentral()
        } else {
            maven { url = uri("https://maven.aliyun.com/repository/public") }
            maven { url = uri("https://maven.aliyun.com/repository/google") }
            maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
            google()
            mavenCentral()
        }
    }
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "build-logic"
include(":convention")
