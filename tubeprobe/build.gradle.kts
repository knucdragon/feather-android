plugins {
    id("com.android.application")
}

// 깃튜브 에뮬레이터 시험 전용 (배포하지 않음)
// - FakeAndroidAuto: 실제 오토처럼 미디어 소리를 가상 장치(REMOTE_SUBMIX)로 가로챔 (깃털 이어폰 시험 도구)
// - RouteProbe: 앱이 고른 출력 기기가 오토 가로채기보다 먼저인지 잼
android {
    namespace = "com.featherx.tubeprobe"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.featherx.tubeprobe"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    // 오토처럼 MediaBrowserCompat으로 붙음 (오토가 쓰는 것 — 프레임워크 MediaBrowser는 목록 바뀜 알림을 못 받음)
    implementation("androidx.media:media:1.7.0")
}
