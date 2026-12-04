pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // 깃튜브: 유튜브 재생 정보 풀이(NewPipe Extractor)는 JitPack에만 있음 — 그 묶음만 받음
        maven("https://jitpack.io") { content { includeGroupByRegex("com\\.github\\..*") } }
    }
}
rootProject.name = "feather-android"
include(":app")
include(":tube")
include(":tubeprobe")
