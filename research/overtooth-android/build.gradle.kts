plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// Which build is this? Every APK and AAR carries "<SDK version>+<commit>[.dirty].<build>" so that a test report can
// name exactly what was tested (docs/VERSIONING.md). <build> is "ci<run number>" on GitHub Actions, "local" otherwise;
// ".dirty" marks uncommitted changes under this folder. versionCode is the number of commits (CI: the run number).
fun gitOut(vararg args: String): String = try {
    providers.exec { commandLine("git", *args); workingDir = rootDir; isIgnoreExitValue = true }.standardOutput.asText.get().trim()
} catch (e: Exception) { "" }
val sdkVersionForId: String = providers.gradleProperty("overtoothSdkVersion").get()
val commitForId = gitOut("rev-parse", "--short=7", "HEAD").ifEmpty { "nogit" }
val dirtyForId = gitOut("status", "--porcelain", "--", ".").lines().any { it.isNotBlank() }
val ciRun: String? = System.getenv("GITHUB_RUN_NUMBER")
extra["overtoothBuildId"] = "$sdkVersionForId+$commitForId${if (dirtyForId) ".dirty" else ""}.${ciRun?.let { "ci$it" } ?: "local"}"
extra["overtoothBuildNumber"] = ciRun?.toIntOrNull() ?: (gitOut("rev-list", "--count", "HEAD").toIntOrNull() ?: 1)
