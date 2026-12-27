plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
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
    namespace = "com.xdm.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.comet.tv"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // The television app is the Android app plus a remote-control layer: same code and pictures, its own manifest.
    sourceSets.getByName("main") {
        manifest.srcFile("src/main/AndroidManifest.xml")
        java.srcDir("../app/src/main/java")
        res.srcDir("../app/src/main/res")
        res.srcDir("src/main/res")
    }
    buildFeatures { compose = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // On-phone AI (MediaPipe LLM Inference).
    implementation("com.google.mediapipe:tasks-genai:0.10.24")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")

    // Per-tab profiles, used to keep incognito tabs' cookies and storage separate.
    implementation("androidx.webkit:webkit:1.12.1")

    // Torrent engine (libtorrent). The CI workflow downloads these jars into app/libs.
    implementation(fileTree("../app/libs") { include("*.jar") })
}
