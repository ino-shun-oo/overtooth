plugins {
    alias(libs.plugins.android.library)
    `maven-publish`
}

val sdkVersion: String = providers.gradleProperty("overtoothSdkVersion").get()

android {
    namespace = "dev.overtooth.sdk"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
        // the ABIs tools/build_native.py builds: phones (arm64, 32-bit arm) and emulators / ChromeOS (x86_64)
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        buildConfigField("String", "SDK_VERSION", "\"$sdkVersion\"")
    }
    buildFeatures { buildConfig = true }
    // The platform-independent core is compiled into this library, so an app needs one AAR. The same sources are
    // built and tested on the JVM by the :sdk-core module.
    sourceSets["main"].java.srcDir("../sdk-core/src/main/java")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    publishing {
        singleVariant("release") { withSourcesJar() }
    }
}

dependencies {
    // @NonNull / @Nullable on the public API, for Kotlin callers and lint. Not packaged: no runtime dependency.
    compileOnly("androidx.annotation:annotation-jvm:1.8.1") { isTransitive = false }
    testImplementation(libs.junit)
}

// The decoder is a native library built outside Gradle (tools/build_native.py) and not kept in Git. Without it the
// AAR would build, publish and then fail on the phone, so its absence stops the build here instead.
val nativeLibraries = listOf("arm64-v8a", "armeabi-v7a", "x86_64").map { layout.projectDirectory.file("src/main/jniLibs/$it/libovertooth.so").asFile }
val checkNativeLibrary = tasks.register("checkNativeLibrary") {
    val files = nativeLibraries
    doLast {
        val missing = files.filter { !it.exists() }
        if (missing.isNotEmpty()) throw GradleException("missing ${missing.joinToString()}: run `python tools/build_native.py` first")
    }
}
tasks.named("preBuild") { dependsOn(checkNativeLibrary) }

// ./gradlew --offline :sdk:publish  ->  dist/maven/dev/overtooth/overtooth-sdk/<version>/
// A plain directory in Maven layout: copy it, serve it, or point a project at it (docs/SDK_GUIDE.md, 2.1).
publishing {
    publications {
        register<MavenPublication>("release") {
            groupId = "dev.overtooth"
            artifactId = "overtooth-sdk"
            version = sdkVersion
            afterEvaluate { from(components["release"]) }
            pom {
                name.set("Overtooth Built-in SDK")
                description.set("Use the microphone of an Overtooth earbud from an Android app while music stays in stereo.")
            }
        }
    }
    repositories {
        maven {
            name = "dist"
            url = uri(rootProject.layout.projectDirectory.dir("dist/maven"))
        }
    }
}
