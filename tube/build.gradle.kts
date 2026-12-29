import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 깃털 튜브 — 깃털 브라우저(안드로이드)의 유튜브 전용 스핀오프 (+ 오토 화면용 카튜브, 소리만 듣는 깃털뮤직)
// 판 번호: tubeVersion만 바꾸면 됨 (GitHub 빌드 번호를 붙임 0.1.0 + 빌드 7 → 0.1.0.7)
val tubeVersion = "0.7.10"
val buildNo = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0).coerceIn(0, 999)
val tubeCode = tubeVersion.split(".").let { (a, b, c) -> (a.toInt() * 10000 + b.toInt() * 100 + c.toInt()) * 1000 + buildNo }
val tubeName = if (buildNo > 0) "$tubeVersion.$buildNo" else tubeVersion
// 깃털뮤직은 판 번호를 따로 (같은 엔진을 쓰지만 앱은 따로)
val musicVersion = "0.2.0"
val musicCode = musicVersion.split(".").let { (a, b, c) -> (a.toInt() * 10000 + b.toInt() * 100 + c.toInt()) * 1000 + buildNo }
val musicName = if (buildNo > 0) "$musicVersion.$buildNo" else musicVersion

android {
    namespace = "com.featherx.tube"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.featherx.tube"
        minSdk = 29
        targetSdk = 35
        versionCode = tubeCode
        versionName = tubeName
        resourceConfigurations += listOf("ko", "en")
    }

    buildFeatures {
        buildConfig = true
    }

    // 앱 두 개 (같은 키로 서명, 구독·기록·설정은 서로 맞춤)
    // phone: 깃튜브 — 폰에서 보는 앱 + 오토 미디어 화면(달리는 중 소리)
    // car: 카튜브 — 오토 게임 칸으로 뜨는 주차 중 영상 앱 (오토 미디어 신고 없음 → 오토가 영상 화면으로 엶)
    flavorDimensions += "app"
    productFlavors {
        create("phone") {
            dimension = "app"
            manifestPlaceholders["carCategory"] = "video"
            buildConfigField("boolean", "CAR", "false")
            buildConfigField("boolean", "MUSIC", "false")
        }
        create("car") {
            dimension = "app"
            applicationIdSuffix = ".car"
            versionNameSuffix = "-car"
            manifestPlaceholders["carCategory"] = "game"
            buildConfigField("boolean", "CAR", "true")
            buildConfigField("boolean", "MUSIC", "false")
        }
        // music: 깃털뮤직 — 같은 재생 엔진으로 소리만 (앨범아트·좋아요·플레이리스트·셔플), 오토 미디어 화면도
        create("music") {
            dimension = "app"
            applicationId = "com.featherx.music"
            versionCode = musicCode
            versionName = musicName
            manifestPlaceholders["carCategory"] = "audio"
            buildConfigField("boolean", "CAR", "false")
            buildConfigField("boolean", "MUSIC", "true")
        }
    }

    signingConfigs {
        create("release") {
            val ks = System.getenv("FB_KEYSTORE")
            if (ks != null) {
                storeFile = file(ks)
                storePassword = System.getenv("FB_KEYSTORE_PASS")
                keyAlias = System.getenv("FB_KEY_ALIAS")
                keyPassword = System.getenv("FB_KEY_PASS")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (System.getenv("FB_KEYSTORE") != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // 재생 정보 풀이 라이브러리가 쓰는 자바 기능을 안드로이드 10에서도
        isCoreLibraryDesugaringEnabled = true
    }

    androidResources {
        noCompress += listOf("ttf", "otf")
    }

    packaging {
        resources.excludes += listOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/*.version", "DebugProbesKt.bin")
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    val media3 = "1.6.1"
    // 깃튜브 플레이어 (영상·소리 따로 받아 합침, 이어폰 우선 출력, 안드로이드 오토 미디어 화면)
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-dash:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-database:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    // 홈·쇼츠·검색 화면은 유튜브 모바일 웹 (깃털 브라우저와 같은 웹 엔진 부품)
    implementation("androidx.webkit:webkit:1.18.0")
    // 안드로이드 오토 연결 여부
    implementation("androidx.car.app:app:1.4.0")
    implementation("androidx.lifecycle:lifecycle-livedata:2.8.7")
    // 유튜브 재생 정보 풀이 (GPL-3.0, NewPipe 앱이 쓰는 판)
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")
    // 미리 기계어로 바꿀 부분(baseline-prof.txt)을 폰에 알려 줌 — 직접 깐 APK에서도 앱 열기·재생이 빨라짐
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
}
