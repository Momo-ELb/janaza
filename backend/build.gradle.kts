import dev.detekt.gradle.plugin.getSupportedKotlinVersion
import kotlinx.kover.gradle.plugin.dsl.AggregationType
import kotlinx.kover.gradle.plugin.dsl.CoverageUnit

plugins {
    kotlin("jvm") version "2.3.21"
    kotlin("plugin.spring") version "2.3.21"
    kotlin("plugin.jpa") version "2.3.21"
    id("org.springframework.boot") version "4.1.2"
    id("io.spring.dependency-management") version "1.1.7"
    id("org.jlleitschuh.gradle.ktlint") version "14.2.0"
    id("dev.detekt") version "2.0.0-alpha.6"
    id("org.jetbrains.kotlinx.kover") version "0.9.11"
}

group = "be.mazipro"
version = "0.0.1-SNAPSHOT"
description = "Janaza BE backend: API, hourly expiry and purge job, content import"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.2.0")
    // Content validation (M2-11, ADR 0006): JSON Schema 2020-12 on Jackson 3, and a YAML 1.2 parser whose events show
    // anchors, aliases and tags. 3.0.6 is the last release built on Jackson 3.1, the line Spring Boot 4.1 manages.
    implementation("com.networknt:json-schema-validator:3.0.6")
    implementation("org.snakeyaml:snakeyaml-engine:3.0.1")
    // Compile scope: the error handler and the content import read the SQLSTATE and the constraint of a violation
    // (PSQLException.serverErrorMessage), never its message (ADR 0003, point 1).
    implementation("org.postgresql:postgresql")
    testImplementation("org.springframework.boot:spring-boot-starter-actuator-test")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-starter-flyway-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server-test")
    testImplementation("org.springframework.boot:spring-boot-starter-validation-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll("-Xjsr305=strict", "-Xannotation-default-target=param-property")
    }
}

allOpen {
    annotation("jakarta.persistence.Entity")
    annotation("jakarta.persistence.MappedSuperclass")
    annotation("jakarta.persistence.Embeddable")
}

tasks.withType<Test> {
    useJUnitPlatform()
    // The content tests read the schemas and examples of ../content (M2-11): a change there runs them again.
    inputs.dir("../content").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("content")
    // application.yaml imports ../infra/.env for bootRun: the tests read no such file, so that the developer's settings
    // (JANAZA_CONTENT_SERVE_DRAFTS=true written by bootstrap.sh) never change their results (M2-12 amendment, point 5).
    // A system property wins over an environment variable of the same name.
    systemProperty(
        "JANAZA_ENV_FILE",
        layout.buildDirectory
            .file("tests-read-no-env-file")
            .get()
            .asFile.path,
    )
    // The environment of the backend tests (M2-16 spec, section 3.1): a test Firebase project, a public address on
    // localhost, and the non-production guard of the deceased names in the database.
    systemProperty("JANAZA_ENVIRONMENT", "test")
    systemProperty("JANAZA_PUBLIC_BASE_URL", "http://localhost:4321")
    // The internal token of the public pages and the address of the team (M2-19 spec, sections 7.1 and 10.3): test values.
    systemProperty("JANAZA_INTERNAL_TOKEN", "test-only-internal-token-0123456789abcdef")
    systemProperty("JANAZA_TEAM_CONTACT_EMAIL", "equipe@janaza.invalid")
}

ktlint {
    version = "1.8.0"
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom("config/detekt/detekt.yml")
}

// detekt runs on its own Kotlin compiler version: keep it instead of the one
// Spring Boot's dependency management applies to every configuration.
configurations.matching { it.name == "detekt" }.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin") {
            useVersion(getSupportedKotlinVersion())
        }
    }
}

// The content of the repository is embedded in the jar (ADR 0006, point 6; M2-12 spec, section 1): the import at startup
// reads classpath:content/, so that the jar carries the content of its commit and a rollback re-imports its own.
tasks.processResources {
    from("../content") {
        include("checklists/**", "directory/**", "schema/*.schema.json")
        into("content")
    }
}

// Coverage rules by package of rules, never a global percentage (M2-12 spec, section 6; CLAUDE.md: checklist selection,
// expiry and anonymisation at 100 %). Each package of rules has its own variant of the jvm variant, filtered on that
// package, with a 100 % bound on lines and on branches; `check` runs its verification.
kover {
    currentProject {
        createVariant("rules") {
            add("jvm")
        }
    }
    reports {
        variant("rules") {
            filters {
                includes {
                    // Checklist selection and freshness (M2-12, M2-13).
                    packages("be.mazipro.janaza.content.rules")
                    // Announcements: validation, the name, the deadlines, the transitions and the single builder of the
                    // responses; the single writer of the announcement table (M2-16 and M2-17 spec, section 4).
                    packages("be.mazipro.janaza.announcement.rules", "be.mazipro.janaza.announcement.lifecycle")
                    // The hourly expiry and purge job (M2-20 spec, section 5).
                    packages("be.mazipro.janaza.retention")
                }
                excludes {
                    // Wiring of the scheduler, checked by RetentionSchedulingTest (M2-20 spec, section 5).
                    classes("be.mazipro.janaza.retention.RetentionScheduling")
                }
            }
            verify {
                rule("rules packages are covered at 100 %") {
                    bound {
                        minValue = 100
                        coverageUnits = CoverageUnit.LINE
                        aggregationForGroup = AggregationType.COVERED_PERCENTAGE
                    }
                    bound {
                        minValue = 100
                        coverageUnits = CoverageUnit.BRANCH
                        aggregationForGroup = AggregationType.COVERED_PERCENTAGE
                    }
                }
            }
        }
    }
}

tasks.check {
    dependsOn("koverVerifyRules")
}

// Only the executable jar is shipped (container image, deployment).
tasks.jar {
    enabled = false
}

tasks.bootJar {
    archiveFileName = "app.jar"
}

// The content validation below adds its own main function: the application keeps its own.
springBoot {
    mainClass = "be.mazipro.janaza.JanazaApplicationKt"
}

// Content validation (M2-11 spec, section 3; ADR 0006), run from backend/ like bootRun, without network or database:
// ./gradlew validateContent
// ./gradlew validateContent --args="--content=../content --base=build/base-content"
val validateContent by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Validates content/ (schemas v1 and the rules of the M2-11 spec): 0 without error, 1 with errors, 2 on a wrong usage."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "be.mazipro.janaza.content.ValidateContentKt"
    workingDir = projectDir
}

// ./gradlew build validates the content of the repository too.
tasks.check {
    dependsOn(validateContent)
}

// The only way to set or clear account.is_admin (M2-15 spec, section 6; ADR 0003, point 3), run from backend/ against the
// database of infra/, like bootRun:
// ./gradlew adminCommand --args="grant <account-id>"
// ./gradlew adminCommand --args="revoke <account-id>"
// ./gradlew adminCommand --args="list"
// The command reads the backend's POSTGRES_* variables; those missing from the environment come from ../infra/.env,
// written by infra/bootstrap.sh, then from the defaults of application.yaml, as for bootRun.
val adminCommand by tasks.registering(JavaExec::class) {
    group = "application"
    description =
        "Grants or revokes the admin role of an account, or lists the admins: 0 done, 1 unknown account or no change, 2 wrong usage."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "be.mazipro.janaza.account.AdminCommandKt"
    workingDir = projectDir
    val envFile = rootProject.file("../infra/.env")
    doFirst {
        // The defaults of application.yaml; the password has none.
        val defaults =
            mutableMapOf(
                "POSTGRES_HOST" to "localhost",
                "POSTGRES_PORT" to "5433",
                "POSTGRES_DB" to "janaza",
                "POSTGRES_USER" to "janaza",
            )
        if (envFile.isFile) {
            envFile
                .readLines()
                .map { it.trim() }
                .filter { it.startsWith("POSTGRES_") && "=" in it }
                .forEach { defaults[it.substringBefore('=')] = it.substringAfter('=') }
        }
        defaults.filterKeys { System.getenv(it) == null }.forEach { (name, value) -> (this as JavaExec).environment(name, value) }
    }
}

// Readable export of the checklists for the partners' review (M1-05; sprint 3 spec, part D; ADR 0006, point 4): one
// self-contained HTML page per checklist in build/review/, after the same validation as validateContent.
// ./gradlew exportChecklistReview --args="--content=../content --out=build/review --commit=<sha>"
val exportChecklistReview by tasks.registering(JavaExec::class) {
    group = "documentation"
    description = "Writes one HTML page per checklist of content/ for the partners' review: 0, 1 with content errors, 2 on a wrong usage."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "be.mazipro.janaza.content.export.ReviewExportKt"
    workingDir = projectDir
}
