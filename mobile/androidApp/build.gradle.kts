import com.android.build.api.variant.HostTestBuilder
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "be.mazipro.janaza"
    compileSdk =
        libs.versions.android.compileSdk
            .get()
            .toInt()

    defaultConfig {
        applicationId = "be.mazipro.janaza"
        minSdk =
            libs.versions.android.minSdk
                .get()
                .toInt()
        targetSdk =
            libs.versions.android.targetSdk
                .get()
                .toInt()
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        debug {
            // en-XA (accents, longer texts) and ar-XB (right to left) for manual RTL checks (ADR 0008, point 7).
            isPseudoLocalesEnabled = true
        }
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests {
            // Robolectric reads the merged resources and assets (Compose resources) of the app.
            isIncludeAndroidResources = true
            all {
                // Robolectric 4.17 on JDK 25 (the Gradle daemon JVM) reaches FileDescriptor internals through
                // jdk.internal.access, which java.base no longer exports by default.
                it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED")
            }
        }
    }

    lint {
        abortOnError = true
        checkDependencies = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

androidComponents {
    // Unit and screenshot tests run on the debug variant only: it has the pseudo-locales and the Compose test activity.
    beforeVariants(selector().withBuildType("release")) { variant ->
        variant.hostTests[HostTestBuilder.UNIT_TEST_TYPE]?.enable = false
    }
}

roborazzi {
    // Reference images of the screenshot tests, committed (ADR 0008, point 7). Outside the scope of
    // infra/ci/check-fictitious-names.sh: they are rendered from test code that the check reads.
    outputDir = file("screenshots")
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.components.resources)
    implementation(platform(libs.koin.bom))
    implementation(libs.koin.android)

    testImplementation(libs.junit4)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.espresso.core)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.snakeyaml)
    testImplementation(libs.ktor.client.core)
    testImplementation(platform(libs.koin.bom))
    testImplementation(libs.koin.test)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
