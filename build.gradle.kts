import org.springframework.boot.gradle.plugin.SpringBootPlugin
import net.ltgt.gradle.errorprone.errorprone
import net.ltgt.gradle.errorprone.CheckSeverity

plugins {
	java
	id("org.springframework.boot") version "4.2.0"
	id("org.graalvm.buildtools.native") version "1.1.20"
	id("net.ltgt.errorprone") version "5.0.0"
	id("gg.jte.gradle") version "3.2.5"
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

configurations.all {
	// One HTTP client for the AWS SDK (url-connection-client): with several on the classpath, the SDK
	// refuses to pick one for clients built without an explicit HTTP client (e.g. in aws-msk-iam-auth)
	exclude(group = "software.amazon.awssdk", module = "apache-client")
	exclude(group = "software.amazon.awssdk", module = "apache5-client")
	exclude(group = "software.amazon.awssdk", module = "netty-nio-client")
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

	// Amazon SQS connector (plain AWS SDK v2) with the lightweight URLConnection HTTP client
	implementation(platform("software.amazon.awssdk:bom:2.61.4"))
	implementation("software.amazon.awssdk:sqs")
	implementation("software.amazon.awssdk:url-connection-client")
	// Amazon MSK: IAM authentication of the Kafka clients (sasl.mechanism=AWS_MSK_IAM)
	runtimeOnly("software.amazon.msk:aws-msk-iam-auth:2.4.1")

	// Admin console: server-rendered JTE templates (compiled at build time) + htmx
	implementation("gg.jte:jte:3.2.5")
	implementation("gg.jte:jte-spring-boot-starter-4:3.2.5")
	jteGenerate("gg.jte:jte-native-resources:3.2.5")
	implementation("org.webjars:webjars-locator-lite")
	implementation("org.webjars.npm:htmx.org:2.0.11")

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
	// Producers of the SQS connector tests: SNS topics and EventBridge rules targeting queues
	testImplementation("software.amazon.awssdk:sns")
	testImplementation("software.amazon.awssdk:eventbridge")

	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

jte {
	// Templates are turned into Java sources at build time: type-checked, no runtime compiler, native-friendly
	generate()
	contentType = gg.jte.ContentType.Html
	sourceDirectory = file("src/main/jte").toPath()
	// Registers the precompiled template classes for the GraalVM native image
	jteExtension("gg.jte.nativeimage.NativeResourcesExtension")
}

graalvmNative {
	binaries.named("main") {
		// Portable binary: runs on any x86-64 / arm64 CPU, not only the build machine's
		buildArgs.add("-march=compatibility")
		if (org.gradle.internal.os.OperatingSystem.current().isLinux) {
			// Everything but glibc linked in: runs on a minimal (distroless) base image
			buildArgs.add("-H:+StaticExecutableWithDynamicLibC")
		}
	}
}

tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
	// The application ships no rules: run with the quickstart ones unless HOOKS_FOUNDRY_RULES_LOCATIONS is set
	environment("HOOKS_FOUNDRY_RULES_LOCATIONS",
		System.getenv("HOOKS_FOUNDRY_RULES_LOCATIONS") ?: "file:examples/quickstart/config/rules/*.yaml")
}

tasks.withType<Test> {
	useJUnitPlatform()
	// The AWS emulator of the tests (compose.yaml) runs with authentication off: any credentials do, and
	// these keep the tests from ever signing requests with real ones
	systemProperty("aws.accessKeyId", "test")
	systemProperty("aws.secretAccessKey", "test")
	systemProperty("aws.region", "us-east-1")
}

tasks.withType<JavaCompile>().configureEach {
	options.errorprone {
		disableAllChecks = true // Only NullAway is enforced; other Error Prone checks stay off
		excludedPaths = ".*/build/generated.*" // Spring AOT and JTE sources are not ours to annotate
		check("NullAway", CheckSeverity.ERROR)
		option("NullAway:AnnotatedPackages", "com.github.vanroy.hooksfoundry")
	}
}
