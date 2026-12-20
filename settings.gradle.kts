rootProject.name = "spektr-gradle-plugin"

pluginManagement {
    repositories {
        // Google's Maven Central mirror first: Central answers CI runners with HTTP 429 when
        // their shared IPs pass its rate limit. Dependency verification still checks every file.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        gradlePluginPortal()
        google()
        mavenCentral()
    }
}