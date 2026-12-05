import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 깃튜브 — 깃털 브라우저(안드로이드)의 유튜브 전용 스핀오프
// 판 번호: tubeVersion만 바꾸면 됨 (GitHub 빌드 번호를 붙임 0.1.0 + 빌드 7 → 0.1.0.7)
val tubeVersion = "0.4.0"
val buildNo = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0).coerceIn(0, 999)
val tubeCode = tubeVersion.split(".").let { (a, b, c) -> (a.toInt() * 10000 + b.toInt() * 100 + c.toInt()) * 1000 + buildNo }
val tubeName = if (buildNo > 0) "$tubeVersion.$buildNo" else tubeVersion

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

    // 안드로이드 오토 판 (오토는 지금 '주차 중 앱'으로 게임 칸만 열어 줌)
    // video: 미디어 앱(소리만) + 영상 칸(구글이 열면 주차 중 영상)
    // game: 미디어 앱(소리만) + 게임 칸(주차 중 영상)
    // screen: 게임 칸만 (미디어 앱 신고를 빼서 오토가 주차 중 화면으로만 열게)
    flavorDimensions += "car"
    productFlavors {
        create("video") {
            dimension = "car"
            manifestPlaceholders["carCategory"] = "video"
        }
        create("game") {
            dimension = "car"
            manifestPlaceholders["carCategory"] = "game"
            versionNameSuffix = "-g"
        }
        create("screen") {
            dimension = "car"
            manifestPlaceholders["carCategory"] = "game"
            versionNameSuffix = "-s"
        }
    }
    sourceSets {
        getByName("video").manifest.srcFile("src/carmedia/AndroidManifest.xml")
        getByName("game").manifest.srcFile("src/carmedia/AndroidManifest.xml")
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
    implementation("androidx.media3:media3-ui:$media3")
    // 홈·쇼츠·검색 화면은 유튜브 모바일 웹 (깃털 브라우저와 같은 웹 엔진 부품)
    implementation("androidx.webkit:webkit:1.18.0")
    // 안드로이드 오토 연결 여부
    implementation("androidx.car.app:app:1.4.0")
    implementation("androidx.lifecycle:lifecycle-livedata:2.8.7")
    // 유튜브 재생 정보 풀이 (GPL-3.0, NewPipe 앱이 쓰는 판)
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
}
