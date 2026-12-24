// AGP 9 : Kotlin est intégré au plugin Android ; sa version vient du plugin Compose.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.google.services) apply false
    alias(libs.plugins.firebase.crashlytics) apply false
    alias(libs.plugins.roborazzi) apply false
    alias(libs.plugins.sonarqube)
}

// SonarQube tourne sur le runner GitHub (.github/workflows/ci.yml) : adresse et jeton viennent de l'environnement.
sonar {
    properties {
        property("sonar.projectKey", "janaza")
        property("sonar.projectName", "Janaza BE")
        property("sonar.sourceEncoding", "UTF-8")
    }
}
project(":app") {
    sonar {
        setAndroidVariant("debug")
        properties {
            property("sonar.coverage.jacoco.xmlReportPaths", "build/reports/coverage/test/debug/report.xml")
            property("sonar.androidLint.reportPaths", "build/reports/lint-results-debug.xml")
            // Le même texte dans plusieurs langues n'est pas du code dupliqué.
            property("sonar.cpd.exclusions", "**/res/values*/**,**/assets/**")
        }
    }
}
