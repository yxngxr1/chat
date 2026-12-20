plugins {
    java
    id("org.springframework.boot") version "3.4.4"
    id("io.spring.dependency-management") version "1.1.7"
}

group = "com.ssau"
version = "0.0.1-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

configurations {
    compileOnly {
        extendsFrom(configurations.annotationProcessor.get())
    }
}

repositories {
    mavenCentral()
}

// Docker Engine 29 support on the Testcontainers 1.x line used by Boot 3.4.
extra["testcontainers.version"] = "1.21.4"

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("redis.clients:jedis")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    compileOnly("org.projectlombok:lombok")
    implementation("org.flywaydb:flyway-core")
    runtimeOnly("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")
    annotationProcessor("org.projectlombok:lombok")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.4.1")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation("org.testcontainers:junit-jupiter")
    testImplementation("org.testcontainers:postgresql")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    implementation("me.paulschwarz:spring-dotenv:4.0.0")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:2.8.5")

    implementation("io.jsonwebtoken:jjwt-api:0.11.5")
    runtimeOnly("io.jsonwebtoken:jjwt-impl:0.11.5")
    runtimeOnly("io.jsonwebtoken:jjwt-jackson:0.11.5")
}

tasks.test {
    useJUnitPlatform { excludeTags("openapi") }
}

tasks.register<Test>("exportOpenApi") {
    description = "Export the HTTP contract from Springdoc against an isolated PostgreSQL."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("openapi") }
    val snapshot = layout.buildDirectory.file("contracts/openapi.json")
    outputs.file(snapshot)
    outputs.file(layout.buildDirectory.file("contracts/samples.json"))
    outputs.upToDateWhen { false }
    systemProperty("openapi.output", snapshot.get().asFile)
}

tasks.bootJar {
    archiveFileName.set("chat.jar")
}

dependencyLocking {
    lockMode.set(LockMode.STRICT)
}

listOf(sourceSets.main.get(), sourceSets.test.get()).forEach { source ->
    listOf(source.compileClasspathConfigurationName, source.runtimeClasspathConfigurationName,
        source.annotationProcessorConfigurationName).forEach { name ->
        configurations.named(name) {
            resolutionStrategy.activateDependencyLocking()
        }
    }
}
