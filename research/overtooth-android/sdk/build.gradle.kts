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
        buildConfigField("String", "SDK_BUILD", "\"${rootProject.extra["overtoothBuildId"]}\"")   // which build (not public API)
        testInstrumentationRunner = "dev.overtooth.sdk.check.LifecycleCheck"   // our own runner: no test library needed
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
    // The SDK goes into other people's apps: any lint warning fails the build (CI runs :sdk:lintRelease).
    lint {
        warningsAsErrors = true
        abortOnError = true
        checkDependencies = false
    }
}

dependencies {
    // @NonNull / @Nullable on the public API, for Kotlin callers and lint. Not packaged: no runtime dependency.
    compileOnly("androidx.annotation:annotation-jvm:1.8.1") { isTransitive = false }
    // ...whose class files name Kotlin's annotation enums; javac warns without them. Compile time only, as above.
    compileOnly("org.jetbrains.kotlin:kotlin-stdlib:2.0.21") { isTransitive = false }
    testImplementation(libs.junit)
    // Life-cycle and endurance checks on an Android runtime (an emulator) live in src/androidTest: a plain
    // android.app.Instrumentation, run with "adb -s <serial> shell am instrument" (tools/run_lifecycle_check.py),
    // never on every connected device at once (so not connectedAndroidTest)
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

// API reference: the public API only (dev.overtooth.sdk and the two dev.overtooth.core types its signatures use, as in
// tools/api_check.py). Strict: a public member without its comment, @param or @return fails the build.
val publicApiSources = files(
    fileTree("src/main/java") { include("dev/overtooth/sdk/*.java") },
    file("../sdk-core/src/main/java/dev/overtooth/core/OvertoothError.java"),
    file("../sdk-core/src/main/java/dev/overtooth/core/OvertoothException.java"),
)
val apiJavadoc = tasks.register<Javadoc>("apiJavadoc") {
    description = "Javadoc of the public API, with doclint; warnings are errors"
    dependsOn("generateReleaseBuildConfig")
    source(publicApiSources)
    classpath = files(android.bootClasspath) + configurations.getByName("releaseCompileClasspath") + files("build/generated/source/buildConfig/release")
    setDestinationDir(layout.buildDirectory.dir("docs/api").get().asFile)
    title = "Overtooth Built-in SDK $sdkVersion"
    (options as StandardJavadocDocletOptions).apply {
        encoding = "UTF-8"
        addStringOption("sourcepath", listOf(file("src/main/java"), file("../sdk-core/src/main/java"), file("build/generated/source/buildConfig/release")).joinToString(File.pathSeparator))
        addStringOption("Xdoclint:all", "-quiet")
        addBooleanOption("Werror", true)
        // no links to the JDK's online reference: the build must not need the network (and a failed fetch is a warning)
    }
}
val javadocJar = tasks.register<Jar>("javadocJar") {
    archiveClassifier.set("javadoc")
    from(apiJavadoc)
}

// ./gradlew --offline :sdk:publish  ->  dist/maven/dev/overtooth/overtooth-sdk/<version>/
// A plain directory in Maven layout: copy it, serve it, or point a project at it (docs/SDK_GUIDE.md, 2.1).
publishing {
    publications {
        register<MavenPublication>("release") {
            groupId = "dev.overtooth"
            artifactId = "overtooth-sdk"
            version = sdkVersion
            afterEvaluate { from(components["release"]) }
            artifact(javadocJar)
            pom {
                name.set("Overtooth Built-in SDK")
                description.set("Use the microphone of an Overtooth earbud from an Android app while music stays in stereo.")
                url.set("https://github.com/ino-shun-oo/overtooth")
                licenses {
                    license {
                        name.set("Apache License, Version 2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0")
                    }
                    license {
                        // libopus, compiled into the native library: see META-INF/overtooth-sdk/THIRD_PARTY_NOTICES.txt
                        name.set("BSD 3-Clause License (libopus)")
                        url.set("https://opus-codec.org/license/")
                    }
                }
                scm { url.set("https://github.com/ino-shun-oo/overtooth") }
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

// Every javac warning is an error in the shipped code, as in :sdk-core ("options" and "classfile" only report the
// toolchain: Java 11 bytecode from a newer JDK, and class files of the Android platform jar).
tasks.withType<JavaCompile>().configureEach {
    if (!name.contains("UnitTest")) options.compilerArgs.addAll(listOf("-Xlint:all,-options,-classfile", "-Werror"))
}
