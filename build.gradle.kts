import org.springframework.boot.gradle.plugin.SpringBootPlugin
import net.ltgt.gradle.errorprone.errorprone
import net.ltgt.gradle.errorprone.CheckSeverity

plugins {
	java
	id("org.springframework.boot") version "4.0.5"
	id("org.graalvm.buildtools.native") version "1.0.0"
	id("net.ltgt.errorprone") version "5.0.0"
}

group = "com.github.vanroy"
version = "0.0.1-SNAPSHOT"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(25)
	}
}

repositories {
	mavenCentral()
}

dependencies {

	errorprone("com.google.errorprone:error_prone_core:2.47.0")
	errorprone("com.uber.nullaway:nullaway:0.13.1")

	compileOnly(platform(SpringBootPlugin.BOM_COORDINATES))
	compileOnly("org.projectlombok:lombok")

	implementation(platform(SpringBootPlugin.BOM_COORDINATES))
	implementation("org.springframework.boot:spring-boot-starter-actuator")
	implementation("org.springframework.boot:spring-boot-starter-flyway")
	implementation("org.springframework.boot:spring-boot-starter-webmvc")
	implementation("org.springframework.boot:spring-boot-starter-data-jdbc")
	implementation("org.springframework.boot:spring-boot-starter-data-redis")
	implementation("org.springframework.boot:spring-boot-starter-validation")
	implementation("org.springframework.boot:spring-boot-starter-kafka")
	implementation("org.springframework.boot:spring-boot-starter-restclient")

	implementation("org.flywaydb:flyway-database-postgresql")

//	implementation("io.cloudevents:cloudevents-spring:4.0.1")
//	implementation("io.cloudevents:cloudevents-kafka:4.0.1")
//	implementation("io.cloudevents:cloudevents-json-jackson:4.0.1")
//	implementation("io.cloudevents:cloudevents-avro-compact:4.0.1")
	implementation("com.jayway.jsonpath:json-path")
	implementation("software.amazon.event.ruler:event-ruler:1.8.2")

	implementation("org.postgresql:postgresql")

	annotationProcessor(platform(SpringBootPlugin.BOM_COORDINATES))
	annotationProcessor("org.projectlombok:lombok")
	annotationProcessor("org.springframework.boot:spring-boot-configuration-processor")

	testImplementation("org.springframework.boot:spring-boot-starter-test")
	testImplementation("org.springframework.boot:spring-boot-docker-compose")
	testImplementation("org.springframework.kafka:spring-kafka-test")
	testImplementation("org.assertj:assertj-db:3.0.1")
	testImplementation("org.wiremock:wiremock:3.13.2")

	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
	useJUnitPlatform()
}

tasks.withType<JavaCompile>().configureEach {
	options.errorprone {
		disableAllChecks = true // Other error-prone checks are disabled
	}
}
