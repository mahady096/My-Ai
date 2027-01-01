plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

dependencies {
    // On-device streaming speech recognition; Bengali model is downloaded separately.
    implementation("com.github.k2-fsa.sherpa-onnx:sherpa-onnx:v1.13.5")
    implementation("org.apache.commons:commons-compress:1.27.1")
}

android {
    namespace = "com.mahady.jarvis"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mahady.jarvis"
        minSdk = 26
        targetSdk = 35
        versionCode = 38
        versionName = "1.4.1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}
