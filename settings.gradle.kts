pluginManagement {
    repositories {
        // Regional mirrors first: the Google Maven CDN is unreliable on some
        // networks, while these mirror the exact same artifacts.
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/central")
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/central")
        google()
        mavenCentral()
        // Xray core gomobile binding (AndroidLibXrayLite)
        maven("https://jitpack.io")
    }
}

rootProject.name = "AralVPN"
include(":app")
