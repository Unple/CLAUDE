plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    // ⚠️ 이 이름(applicationId)을 Google Cloud의 "Android 클라이언트" 등록 때 그대로 입력해야 합니다.
    namespace = "com.galaxy.drivesync"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.galaxy.drivesync"
        minSdk = 26          // 안드로이드 8.0 이상 (거의 모든 갤럭시)
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        viewBinding = true
    }
}

dependencies {
    // 화면 기본 부품
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")

    // ⏰ 알람 시계 (앱을 꺼도 주기적으로 동기화)
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    // 🔑 구글 로그인 / 드라이브 권한 받기
    implementation("com.google.android.gms:play-services-auth:21.2.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")

    // 📮 인터넷으로 파일 보내기
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
