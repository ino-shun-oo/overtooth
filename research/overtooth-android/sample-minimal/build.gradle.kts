plugins {
    alias(libs.plugins.android.application)
}

// The smallest app that uses the Overtooth Built-in SDK: one Activity, no other library.
// It depends on the published artifact, exactly as a project outside this repository would:
//     ./gradlew --offline :sdk:publish            (once, and after every SDK change)
//     ./gradlew --offline :sample-minimal:assembleDebug
android {
    namespace = "dev.overtooth.sample"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.overtooth.sample"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation("dev.overtooth:overtooth-sdk:${providers.gradleProperty("overtoothSdkVersion").get()}")
}
