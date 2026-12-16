import org.springframework.boot.gradle.plugin.SpringBootPlugin
import net.ltgt.gradle.errorprone.errorprone
import net.ltgt.gradle.errorprone.CheckSeverity

plugins {
	java
	id("org.springframework.boot") version "4.2.0"
	id("org.graalvm.buildtools.native") version "1.1.20"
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

	errorprone("com.google.errorprone:error_prone_core:2.53.0")
	errorprone("com.uber.nullaway:nullaway:0.14.4")

	compileOnly(platform(SpringBootPlugin.BOM_COORDINATES))
	compileOnly("org.projectlombok:lombok")

	implementation(platform(SpringBootPlugin.BOM_COORDINATES))
	implementation("org.springframework.boot:spring-boot-starter-actuator")
	implementation("org.springframework.boot:spring-boot-starter-flyway")
	implementation("org.springframework.boot:spring-boot-starter-webmvc")
	implementation("org.springframework.boot:spring-boot-starter-data-jdbc")
	implementation("org.springframework.boot:spring-boot-starter-validation")
	implementation("org.springframework.boot:spring-boot-starter-kafka")

	implementation("org.flywaydb:flyway-database-postgresql")

//	implementation("io.cloudevents:cloudevents-spring:4.0.1")
//	implementation("io.cloudevents:cloudevents-kafka:4.0.1")
//	implementation("io.cloudevents:cloudevents-json-jackson:4.0.1")
//	implementation("io.cloudevents:cloudevents-avro-compact:4.0.1")
	implementation("com.jayway.jsonpath:json-path")
	implementation("software.amazon.event.ruler:event-ruler:2.3.0")

	implementation("org.postgresql:postgresql")

	annotationProcessor(platform(SpringBootPlugin.BOM_COORDINATES))
	annotationProcessor("org.projectlombok:lombok")
	annotationProcessor("org.springframework.boot:spring-boot-configuration-processor")

	testImplementation("org.springframework.boot:spring-boot-starter-test")
	testImplementation("org.springframework.boot:spring-boot-docker-compose")
	testImplementation("org.springframework.kafka:spring-kafka-test")
	testImplementation("org.assertj:assertj-db:3.0.2")
	testImplementation("org.wiremock:wiremock:3.13.2")

	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
	useJUnitPlatform()
}

tasks.withType<JavaCompile>().configureEach {
	options.errorprone {
		disableAllChecks = true // Only NullAway is enforced; other Error Prone checks stay off
		excludedPaths = ".*/build/generated/.*" // Spring AOT sources are not ours to annotate
		check("NullAway", CheckSeverity.ERROR)
		option("NullAway:AnnotatedPackages", "com.github.vanroy.hooksfoundry")
	}
}
