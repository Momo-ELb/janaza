pluginManagement {
    repositories {
        mavenCentral() // Kover 0.9.11 is only published there
        gradlePluginPortal()
    }
}

plugins {
    // Downloads the JDK 25 toolchain when it is not installed locally.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "janaza-backend"
