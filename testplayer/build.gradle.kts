// A pretend music app, only installed on the test emulator, so the 播放 button can be tested
// the way YouTube Music / Spotify behave (not open, or open but not playing).
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "tw.aliang.testplayer"
    compileSdk = 35
    defaultConfig { applicationId = "tw.aliang.testplayer"; minSdk = 26; targetSdk = 35; versionCode = 1; versionName = "1" }
    signingConfigs { getByName("debug") { storeFile = file("../app/debug.keystore"); storePassword = "android"; keyAlias = "androiddebugkey"; keyPassword = "android" } }
    buildTypes { getByName("release") { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("debug") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    lint { abortOnError = false; checkReleaseBuilds = false }
}
