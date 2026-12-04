plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.nightshift.claude"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.nightshift.claude"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
}
