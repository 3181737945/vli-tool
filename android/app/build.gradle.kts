plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.linlang.vli"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.linlang.vli"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            // 个人自用工具，未做混淆；正式分发前请自行配置签名与混淆。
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
}

dependencies {
    // 唯一的第三方依赖：生成备用登录二维码。网络与 JSON 全部用系统 API
    // （HttpURLConnection + org.json），界面用原生 View。
    implementation("com.google.zxing:core:3.5.3")
}
