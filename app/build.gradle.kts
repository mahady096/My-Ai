plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mahady.jarvis"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mahady.jarvis"
        minSdk = 26
        targetSdk = 35
        versionCode = 30
        versionName = "1.0.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}
