import org.springframework.boot.gradle.plugin.SpringBootPlugin
import net.ltgt.gradle.errorprone.errorprone
import net.ltgt.gradle.errorprone.CheckSeverity

plugins {
	java
	jacoco
	id("org.springframework.boot") version "4.2.1"
	id("org.graalvm.buildtools.native") version "1.1.21"
	id("net.ltgt.errorprone") version "5.2.0"
	id("gg.jte.gradle") version "3.2.5"
}

group = "com.github.vanroy"
// Release builds pass the tag's version (-PreleaseVersion=1.2.3, see Dockerfile); everything else is a snapshot
version = providers.gradleProperty("releaseVersion").getOrElse("0.1.0-SNAPSHOT")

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
	// Same for the Azure SDK: the JDK HttpClient (azure-core-http-jdk-httpclient) instead of Netty
	exclude(group = "com.azure", module = "azure-core-http-netty")
}

dependencies {

	errorprone("com.google.errorprone:error_prone_core:2.54.0")
	errorprone("com.uber.nullaway:nullaway:0.14.4")

	compileOnly(platform(SpringBootPlugin.BOM_COORDINATES))
	compileOnly("org.projectlombok:lombok")

	implementation(platform(SpringBootPlugin.BOM_COORDINATES))
	implementation("org.springframework.boot:spring-boot-starter-actuator")
	implementation("org.springframework.boot:spring-boot-starter-flyway")
	implementation("org.springframework.boot:spring-boot-starter-webmvc")
	implementation("org.springframework.boot:spring-boot-starter-jdbc")
	implementation("org.springframework.boot:spring-boot-starter-validation")
	implementation("org.springframework.boot:spring-boot-starter-kafka")

	implementation("org.flywaydb:flyway-database-postgresql")

	// Amazon SQS connector (plain AWS SDK v2) with the lightweight URLConnection HTTP client
	implementation(platform("software.amazon.awssdk:bom:2.61.4"))
	implementation("software.amazon.awssdk:sqs")
	implementation("software.amazon.awssdk:url-connection-client")
	// Amazon MSK: IAM authentication of the Kafka clients (sasl.mechanism=AWS_MSK_IAM)
	runtimeOnly("software.amazon.msk:aws-msk-iam-auth:2.4.1")

	// Azure Service Bus and Storage Queue connectors, Entra ID (managed / workload identity) for them and
	// Event Hubs (Kafka OAUTHBEARER), passwordless PostgreSQL (JDBC authentication plugin)
	implementation(platform("com.azure:azure-sdk-bom:1.3.10"))
	implementation("com.azure:azure-messaging-servicebus")
	implementation("com.azure:azure-storage-queue")
	implementation("com.azure:azure-identity")
	implementation("com.azure:azure-core-http-jdk-httpclient")
	runtimeOnly("com.azure:azure-identity-extensions")

	// Admin console: server-rendered JTE templates (compiled at build time) + htmx
	implementation("gg.jte:jte:3.2.5")
	implementation("gg.jte:jte-spring-boot-starter-4:3.2.5")
	jteGenerate("gg.jte:jte-native-resources:3.2.5")
	implementation("org.webjars:webjars-locator-lite")
	implementation("org.webjars.npm:htmx.org:4.0.2")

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
	// Generates the published OpenAPI description from the controllers (OpenApiSpecIT). Test-only: its runtime
	// generation is broken in the native image (swagger-core's Jackson mix-ins are not applied)
	testImplementation("org.springdoc:springdoc-openapi-starter-webmvc-api:3.3.0")
	testImplementation("org.wiremock:wiremock:3.13.3")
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

springBoot {
	// Version shown by /actuator/info; no build time, so unchanged sources keep their build cached
	buildInfo {
		excludes = setOf("time")
	}
}

tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
	// The application ships no rules: run with the quickstart ones unless HOOKS_FOUNDRY_RULES_LOCATIONS is set
	environment("HOOKS_FOUNDRY_RULES_LOCATIONS",
		System.getenv("HOOKS_FOUNDRY_RULES_LOCATIONS") ?: "file:examples/quickstart/config/rules/*.yaml")
	// Local development: let webhooks reach receivers on localhost (blocked by default, SSRF protection)
	environment("HOOKS_FOUNDRY_DELIVERY_HTTP_DESTINATIONS_ALLOW_PRIVATE_NETWORKS",
		System.getenv("HOOKS_FOUNDRY_DELIVERY_HTTP_DESTINATIONS_ALLOW_PRIVATE_NETWORKS") ?: "true")
}

tasks.withType<Test> {
	useJUnitPlatform()
	// The AWS emulator of the tests (compose.yaml) runs with authentication off: any credentials do, and
	// these keep the tests from ever signing requests with real ones
	systemProperty("aws.accessKeyId", "test")
	systemProperty("aws.secretAccessKey", "test")
	systemProperty("aws.region", "us-east-1")
	// Azurite (Node.js) closes idle connections after 5s: drop them sooner on the client side, or a request
	// sent on a connection being closed can hang until the response timeout (Storage queue connector tests)
	systemProperty("jdk.httpclient.keepalive.timeout", "3")
}

jacoco {
	toolVersion = "0.8.16" // Java 25 class files need 0.8.14+
}

tasks.test {
	// Unit and integration tests run in this one task: the report covers both
	finalizedBy(tasks.jacocoTestReport)
}

tasks.jacocoTestReport {
	reports {
		xml.required = true
		html.required = true
	}
	// Generated code (JTE templates) and the bootstrap class are not ours to test
	classDirectories.setFrom(files(classDirectories.files.map {
		fileTree(it) { exclude("gg/jte/generated/**", "**/Application*") }
	}))
}

tasks.withType<JavaCompile>().configureEach {
	options.errorprone {
		disableAllChecks = true // Only NullAway is enforced; other Error Prone checks stay off
		excludedPaths = ".*/build/generated.*" // Spring AOT and JTE sources are not ours to annotate
		check("NullAway", CheckSeverity.ERROR)
		option("NullAway:AnnotatedPackages", "com.github.vanroy.hooksfoundry")
	}
}
