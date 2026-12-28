// Maven Central rate-limits GitHub Actions (429). Gradle only moves to the next repository on 404, not on rate limiting,
// so on CI we go through Maven Central's GCS mirror first; locally we still use Maven Central first, with the mirror only as a fallback when not found (some networks can't reach GCS).
// In settings, pluginManagement is evaluated separately before other blocks, so each place decides on its own.
pluginManagement {
    val gcs = "https://maven-central.storage-download.googleapis.com/maven2/"
    val ci = System.getenv("CI") == "true"
    repositories {
        google()
        if (ci) maven(gcs)
        mavenCentral()
        if (!ci) maven(gcs)
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    val gcs = "https://maven-central.storage-download.googleapis.com/maven2/"
    val ci = System.getenv("CI") == "true"
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        if (ci) maven(gcs)
        mavenCentral()
        if (!ci) maven(gcs)
    }
}
rootProject.name = "Claire"
include(":core", ":app")
