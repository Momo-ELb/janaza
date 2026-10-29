import dev.detekt.gradle.plugin.getSupportedKotlinVersion

plugins {
    kotlin("jvm") version "2.3.21"
    kotlin("plugin.spring") version "2.3.21"
    kotlin("plugin.jpa") version "2.3.21"
    id("org.springframework.boot") version "4.1.2"
    id("io.spring.dependency-management") version "1.1.7"
    id("org.jlleitschuh.gradle.ktlint") version "14.2.0"
    id("dev.detekt") version "2.0.0-alpha.6"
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
    runtimeOnly("org.postgresql:postgresql")
    testImplementation("org.springframework.boot:spring-boot-starter-actuator-test")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-starter-flyway-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server-test")
    testImplementation("org.springframework.boot:spring-boot-starter-validation-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    // The tests of the reference tables read which constraint refused a row (PSQLException.serverErrorMessage).
    testImplementation("org.postgresql:postgresql")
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
