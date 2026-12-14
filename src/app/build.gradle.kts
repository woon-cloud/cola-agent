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
        versionCode = 104
        versionName = "0.10.29"

        // v0.10.29(104): 콜라 네이티브(libcola_sd.so)는 arm64-v8a만 넣는다.
        // TFLite AAR이 x86·armeabi-v7a용 .so까지 들고 오므로 필요한 ABI만 남겨 APK를 줄인다.
        ndk {
            abiFilters += "arm64-v8a"
        }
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
    // v0.10.29(104): 온디바이스 자동 인식(selfie_multiclass_256x256.tflite)용 표준 TFLite 인터프리터
    implementation("org.tensorflow:tensorflow-lite:2.16.1")
}
