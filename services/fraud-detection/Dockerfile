# syntax=docker/dockerfile:1.7
# Multi-stage Dockerfile for fraud-detection (:8083)
# Build context: repository root (.)

# =============================================================================
# Stage 1: Build fraud-detection Gradle bootJar
# =============================================================================
FROM eclipse-temurin:25-jdk-alpine AS builder

WORKDIR /workspace/services/fraud-detection

COPY services/fraud-detection/gradle gradle
COPY services/fraud-detection/gradlew gradlew
COPY services/fraud-detection/build.gradle build.gradle
COPY services/fraud-detection/settings.gradle settings.gradle
COPY services/fraud-detection/src src

RUN --mount=type=cache,target=/root/.gradle/caches \
    --mount=type=cache,target=/root/.gradle/wrapper \
    chmod +x gradlew && ./gradlew bootJar --no-daemon -x test && \
    JAR_FILE=$(find build/libs -maxdepth 1 -type f -name '*.jar' ! -name '*-plain.jar' | head -n 1) && \
    test -n "$JAR_FILE" && cp "$JAR_FILE" /workspace/app.jar

# =============================================================================
# Stage 2: Minimal hardened Java 25 JRE runtime
# =============================================================================
FROM eclipse-temurin:25-jre-alpine AS runtime

ENV SERVER_PORT=8083 \
    JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"

RUN apk add --no-cache curl && \
    addgroup -S banking && adduser -S banking -G banking

WORKDIR /app
RUN mkdir -p /app/logs /app/key && chown -R banking:banking /app

COPY --from=builder --chown=banking:banking /workspace/app.jar /app/app.jar

USER banking

EXPOSE 8083

HEALTHCHECK --interval=10s --timeout=5s --start-period=60s --retries=10 \
    CMD curl -fsS "http://127.0.0.1:${SERVER_PORT}/actuator/health" || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
