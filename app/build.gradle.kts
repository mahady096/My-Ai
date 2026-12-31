plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    // On-device streaming speech recognition; Bengali model is downloaded separately.
    dependencies {
        implementation("com.github.k2-fsa.sherpa-onnx:sherpa-onnx:v1.13.5")
    }
}

android {
    namespace = "com.mahady.jarvis"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mahady.jarvis"
        minSdk = 26
        targetSdk = 35
        versionCode = 36
        versionName = "1.3.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}
