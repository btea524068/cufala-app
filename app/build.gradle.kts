plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val verCode = (System.getenv("APP_VERSION_CODE") ?: "1").toInt()
val verName = System.getenv("APP_VERSION_NAME") ?: "1.0"

android {
    namespace = "tw.aliang.kaiche"
    compileSdk = 35
    defaultConfig {
        applicationId = "tw.aliang.kaiche"
        minSdk = 26
        targetSdk = 35
        versionCode = verCode
        versionName = verName
        // Shared keys for giving the app to others later; empty unless set as build secrets.
        buildConfigField("String", "TDX_ID", "\"${System.getenv("BUILTIN_TDX_ID") ?: ""}\"")
        buildConfigField("String", "TDX_SECRET", "\"${System.getenv("BUILTIN_TDX_SECRET") ?: ""}\"")
        buildConfigField("String", "CWA_KEY", "\"${System.getenv("BUILTIN_CWA_KEY") ?: ""}\"")
    }
    signingConfigs {
        // Fixed key kept in the (private) repo so each new version installs over the old one.
        getByName("debug") {
            storeFile = file("debug.keystore"); storePassword = "android"; keyAlias = "androiddebugkey"; keyPassword = "android"
        }
    }
    buildTypes {
        getByName("release") { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("debug") }
    }
    buildFeatures { buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    sourceSets["main"].java.srcDirs("src/main/java", "../core/src/main/kotlin")
    lint { abortOnError = false; checkReleaseBuilds = false }
}

dependencies {
    // map on the main screen (tiles from 內政部國土測繪中心 臺灣通用電子地圖)
    implementation("org.osmdroid:osmdroid-android:6.1.20")
}
