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
        versionCode = rootProject.extra["overtoothBuildNumber"] as Int
        versionName = rootProject.extra["overtoothBuildId"] as String
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }
    buildTypes {
        // As a store build would be: shrunk by R8. The SDK brings its own keep rules (consumer-rules.pro), so the app
        // adds none. Signed with the debug key here only so that it can be installed for a test.
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    lint {
        // The dependency is written out in full on purpose: this is how a project outside this repository adds it.
        disable += "UseTomlInstead"
        // allowBackup="false" keeps the sample out of every backup; per-version backup rule files would be noise here.
        disable += "DataExtractionRules"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation("dev.overtooth:overtooth-sdk:${providers.gradleProperty("overtoothSdkVersion").get()}")
}
