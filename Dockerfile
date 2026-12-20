# syntax=docker/dockerfile:1
# Hooks Foundry production image: GraalVM native executable on a distroless base.
#   docker build -t hooks-foundry .
# Configuration: environment variables, or YAML files mounted in /etc/hooks-foundry/
# (application.yaml) and rule files in /etc/hooks-foundry/rules/.

# ---------- build ----------
FROM ghcr.io/graalvm/native-image-community:25 AS build
# gradlew needs xargs
RUN microdnf install -y findutils && microdnf clean all
WORKDIR /workspace
# Use the GraalVM JDK of this image for the Java 25 toolchain, never download one
ENV GRADLE_OPTS="-Dorg.gradle.java.installations.auto-download=false -Dorg.gradle.daemon=false"

# Gradle wrapper and build scripts first: dependency resolution stays cached while sources change
COPY gradlew settings.gradle.kts build.gradle.kts lombok.config ./
COPY gradle gradle
RUN --mount=type=cache,target=/root/.gradle ./gradlew --quiet dependencies > /dev/null

COPY src src
# Release version (e.g. 1.2.3), recorded in the executable's build info (/actuator/info)
ARG VERSION=dev
RUN --mount=type=cache,target=/root/.gradle ./gradlew --quiet nativeCompile -PreleaseVersion="${VERSION}" \
 && cp build/native/nativeCompile/hooks-foundry /workspace/hooks-foundry

# ---------- runtime ----------
# glibc + CA certificates, no shell, no package manager; runs as uid 65532
FROM gcr.io/distroless/base-debian13:nonroot
ARG VERSION=dev
LABEL org.opencontainers.image.title="Hooks Foundry" \
      org.opencontainers.image.description="Webhooks platform: Kafka events in, signed webhooks out" \
      org.opencontainers.image.source="https://github.com/vanroy/hooks-foundry" \
      org.opencontainers.image.licenses="MIT" \
      org.opencontainers.image.version="${VERSION}"

COPY --from=build /workspace/hooks-foundry /app/hooks-foundry

# Optional configuration (application.yaml, application-<profile>.yaml) and rule files
ENV SPRING_CONFIG_ADDITIONAL_LOCATION="optional:file:/etc/hooks-foundry/" \
    HOOKS_FOUNDRY_RULES_LOCATIONS="file:/etc/hooks-foundry/rules/*.yaml,file:/etc/hooks-foundry/rules/*.yml"

USER nonroot
EXPOSE 8080
ENTRYPOINT ["/app/hooks-foundry"]
