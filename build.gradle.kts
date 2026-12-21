plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "run.freefall.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "run.freefall.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-android-preview"
    }
}
