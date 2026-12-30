import java.util.zip.ZipFile
import org.springframework.boot.gradle.tasks.bundling.BootJar

plugins {
    kotlin("jvm") version "2.3.21"
    kotlin("plugin.spring") version "2.3.21"
    kotlin("plugin.jpa") version "2.3.21"
    id("org.springframework.boot") version "4.2.1"
    id("io.spring.dependency-management") version "1.1.7"
}

group = "com.melltok"
version = "1.0.0"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(17))
    }
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("io.micrometer:micrometer-registry-prometheus")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.3.1")
    implementation("org.springframework.security:spring-security-crypto")
    implementation("dev.samstevens.totp:totp:1.7.1") {
        isTransitive = false
    }
    implementation("commons-codec:commons-codec")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    runtimeOnly("org.postgresql:postgresql")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("com.h2database:h2")
    testImplementation("org.mockito.kotlin:mockito-kotlin:5.4.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
    useJUnitPlatform()
}

// Inspect the assembled archive: Spring Boot can add tools beyond runtimeClasspath.
tasks.named<BootJar>("bootJar") {
    doLast {
        ZipFile(archiveFile.get().asFile).use { jar ->
            val prefix = "META-INF/third-party/"
            val index = checkNotNull(jar.getEntry(prefix + "libraries.txt")) {
                "Missing third-party license index in executable JAR"
            }
            val notices = listOf(
                "README", "Apache-2.0", "CC0-1.0", "EPL-1.0", "EPL-2.0", "LGPL-2.1",
                "antlr4", "istack", "istack-NOTICE", "logback", "protobuf", "swagger-ui-NOTICE", "totp"
            )
            notices.forEach { name ->
                check((jar.getEntry("$prefix$name.txt")?.size ?: 0) > 0) { "Missing notice: $name" }
            }
            val listed = jar.getInputStream(index).bufferedReader().useLines { lines ->
                lines.map { it.substringBefore(" | ") }.toSet()
            }
            val bundled = jar.entries().asSequence().map { it.name }
                .filter { it.startsWith("BOOT-INF/lib/") && it.endsWith(".jar") }
                .map { it.substringAfterLast('/') }.toSet()
            check(bundled == listed) {
                "Update META-INF/third-party/libraries.txt and notices. " +
                    "Missing: ${bundled - listed}. Obsolete: ${listed - bundled}."
            }
        }
    }
}
