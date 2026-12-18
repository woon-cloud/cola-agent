plugins {
    id("com.android.application")
}

android {
    namespace = "kr.personalagent.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "kr.personalagent.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 194
        versionName = "0.11.19"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.core:core:1.16.0")
    implementation("com.google.guava:guava:33.4.8-android")
    implementation("com.google.mlkit:genai-prompt:1.0.0")
    // 184: 승운님 지시로 엔진 업데이트 동봉. Maven 정식은 6.0.0(b11887)뿐이라
    // Sonatype 6.1.0-SNAPSHOT(2026-11-15 빌드, llama.cpp b12408) 고정본을 쓴다.
    implementation("net.ladenthin:llama-android:6.1.0-20261115.100815-3") // 185 피클: 스냅샷 고유빌드 고정
    implementation("com.google.ai.edge.litert:litert:1.4.2")
}
