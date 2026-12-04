# syntax=docker/dockerfile:1.7
# Multi-stage Dockerfile for account-service (:8082)
# Build context: repository root (.)

# =============================================================================
# Stage 1: Build shared utility & security libraries into mavenLocal
# =============================================================================
FROM maven:3.9.9-eclipse-temurin-25-alpine AS library-builder

WORKDIR /workspace

COPY library/utility/pom.xml library/utility/pom.xml
COPY library/security/pom.xml library/security/pom.xml
RUN mvn -f library/utility/pom.xml -B dependency:go-offline && \
    mvn -f library/security/pom.xml -B dependency:go-offline

COPY library/utility/src library/utility/src
RUN mvn -f library/utility/pom.xml -B -DskipTests clean install

COPY library/security/src library/security/src
RUN mvn -f library/security/pom.xml -B -DskipTests clean install

# =============================================================================
# Stage 2: Build account-service Gradle bootJar (glibc JDK for protoc gRPC codegen)
# =============================================================================
FROM eclipse-temurin:25-jdk AS service-builder

WORKDIR /workspace

COPY --from=library-builder /root/.m2 /root/.m2

COPY services/account-service/gradle services/account-service/gradle
COPY services/account-service/gradlew services/account-service/gradlew
COPY services/account-service/build.gradle services/account-service/build.gradle
COPY services/account-service/settings.gradle services/account-service/settings.gradle
COPY services/account-service/src services/account-service/src

WORKDIR /workspace/services/account-service
RUN --mount=type=cache,target=/root/.gradle/caches \
    --mount=type=cache,target=/root/.gradle/wrapper \
    chmod +x gradlew && ./gradlew bootJar --no-daemon -x test && \
    JAR_FILE=$(find build/libs -maxdepth 1 -type f -name '*.jar' ! -name '*-plain.jar' | head -n 1) && \
    test -n "$JAR_FILE" && cp "$JAR_FILE" /workspace/app.jar

# =============================================================================
# Stage 3: Minimal hardened Java 25 JRE runtime
# =============================================================================
FROM eclipse-temurin:25-jre-alpine AS runtime

ENV SERVER_PORT=8082 \
    JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"

RUN apk add --no-cache curl && \
    addgroup -S banking && adduser -S banking -G banking

WORKDIR /app
RUN mkdir -p /app/logs /app/key && chown -R banking:banking /app

COPY --from=service-builder --chown=banking:banking /workspace/app.jar /app/app.jar

USER banking

EXPOSE 8082

HEALTHCHECK --interval=10s --timeout=5s --start-period=60s --retries=10 \
    CMD curl -fsS "http://127.0.0.1:${SERVER_PORT}/actuator/health" || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
