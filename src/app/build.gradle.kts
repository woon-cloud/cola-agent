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
        versionCode = 130
        versionName = "0.10.55"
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
    implementation("net.ladenthin:llama-android:6.0.0")
    implementation("com.google.ai.edge.litert:litert:1.4.2")
}
