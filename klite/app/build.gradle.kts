plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    signingConfigs {
        // The private key comes from GitHub secrets at build time. Without it the normal debug key is used.
        System.getenv("KS_FILE")?.let { f ->
            getByName("debug") {
                storeFile = file(f)
                storePassword = System.getenv("KS_PASS")
                keyAlias = "comet"
                keyPassword = System.getenv("KS_PASS")
            }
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
