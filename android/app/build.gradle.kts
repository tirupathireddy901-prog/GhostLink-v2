plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.ghostlink"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.ghostlink"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "2.1.0"
    }
    buildTypes { release { isMinifyEnabled = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // Google's WebRTC for Android, repackaged on Maven Central. If Gradle cannot find this version,
    // use the newest one from https://central.sonatype.com/artifact/io.getstream/stream-webrtc-android
    implementation("io.getstream:stream-webrtc-android:1.3.10")
    implementation("androidx.core:core-ktx:1.13.1")
}
