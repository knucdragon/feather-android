import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 판 번호는 한 곳에서: featherVersion만 바꾸면 됨
// 앱 안 업데이트가 빌드마다 새 버전을 알아보게 GitHub 빌드 번호를 붙임 (0.3.1 + 빌드 31 → 0.3.1.31, 번호 301031)
val featherVersion = "0.3.4"
val buildNo = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0).coerceIn(0, 999)
val featherCode = featherVersion.split(".").let { (a, b, c) -> (a.toInt() * 10000 + b.toInt() * 100 + c.toInt()) * 1000 + buildNo }
val featherName = if (buildNo > 0) "$featherVersion.$buildNo" else featherVersion

android {
    namespace = "com.featherx.browser"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.featherx.browser"
        minSdk = 29
        targetSdk = 35
        versionCode = featherCode
        versionName = featherName
        resourceConfigurations += listOf("ko", "en")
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
            // 대전제: 작고 빠르게 — 안 쓰는 코드·리소스 제거
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (System.getenv("FB_KEYSTORE") != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        // 방패 표·글꼴은 압축하지 않고 넣어 앱에서 메모리 매핑으로 바로 읽음 (자바 힙을 쓰지 않음)
        noCompress += listOf("fbs", "ttf", "woff2")
    }

    packaging {
        resources.excludes += listOf("META-INF/*.kotlin_module", "kotlin/**", "DebugProbesKt.bin", "META-INF/*.version")
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    // 웹 엔진 새 기능(뒤로 가기 캐시·문서 시작 스크립트·비밀 탭 프로필·미리 연결) — 엔진이 지원할 때만 씀
    implementation("androidx.webkit:webkit:1.18.0")
    // 시작 경로를 설치 직후 미리 기계어로 (baseline-prof.txt) — 스토어 밖 설치에서도 적용되게
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    // 기기 안 AI 요약 (지원 휴대폰에서만 씀, 앱 시작 때는 불리지 않음)
    implementation("com.google.mlkit:genai-summarization:1.0.0-beta1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
