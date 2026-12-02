plugins {
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

dependencies {
    testImplementation(libs.junit)
}

tasks.test {
    testLogging { events("failed"); showStandardStreams = false }
}

// Every javac warning is an error in the engine: it ships inside the SDK. (-Xlint:all minus "options", which only
// complains that Java 11 bytecode is built by a newer JDK.)
tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.addAll(listOf("-Xlint:all,-options", "-Werror"))
}
