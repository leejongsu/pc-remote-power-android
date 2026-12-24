plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "kr.jongsu.pcremotepower"
    compileSdk = 35

    defaultConfig {
        applicationId = "kr.jongsu.pcremotepower"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "2.1.0"
    }

    // v2.0.0: GitHub Actions 러너가 매번 새 임시 키를 만드는 문제를 막기 위해
    // 고정 디버그 서명 키(PKCS12)를 저장소에 두고 모든 빌드가 같은 서명을 쓰게 합니다.
    // 이렇게 해야 앱 내 [업데이트 확인]으로 받은 새 APK 가 기존 앱 위에 덮어 설치됩니다.
    // (디버그 전용 키이며 비밀번호는 공개된 디버그 값입니다.)
    signingConfigs {
        getByName("debug") {
            storeFile = file("keystore/pc-power-debug.p12")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
            storeType = "PKCS12"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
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

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    testImplementation("junit:junit:4.13.2")
}
