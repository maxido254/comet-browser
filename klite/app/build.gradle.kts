plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    signingConfigs {
        // One fixed key for every build, so a new APK installs over the old one and keeps its data.
        getByName("debug") {
            storeFile = System.getenv("KS_FILE")?.let { file(it) } ?: rootProject.file("comet.jks")
            storePassword = System.getenv("KS_PASS") ?: "cometcomet"
            keyAlias = "comet"
            keyPassword = System.getenv("KS_PASS") ?: "cometcomet"
        }
    }
    namespace = "com.maxido.klite"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.maxido.klite"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "1.0.0.1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
}
