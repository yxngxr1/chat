plugins {
    kotlin("jvm") version "2.3.21"
    id("org.springframework.boot") version "4.1.4"
}

group = "com.ssau"
kotlin { jvmToolchain(21) }
repositories { mavenCentral() }

dependencies {
    implementation(platform(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES))
    implementation(platform("org.springframework.cloud:spring-cloud-dependencies:2025.1.6"))
    implementation("org.springframework.cloud:spring-cloud-starter-gateway-server-webflux")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation(kotlin("reflect"))
    // Reactor Netty brings only the Intel macOS resolver by default.
    runtimeOnly("io.netty:netty-resolver-dns-native-macos::osx-aarch_64")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test { useJUnitPlatform() }
tasks.bootJar { archiveFileName.set("gateway.jar") }

dependencyLocking { lockMode.set(LockMode.STRICT) }
listOf("compileClasspath", "runtimeClasspath", "testCompileClasspath", "testRuntimeClasspath").forEach {
    configurations.named(it) { resolutionStrategy.activateDependencyLocking() }
}
