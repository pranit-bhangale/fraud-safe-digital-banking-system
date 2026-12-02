# syntax=docker/dockerfile:1.7

# =============================================================================
# Stage 1: Build shared Maven libraries (utility & security) into mavenLocal
# =============================================================================
FROM maven:3.9.9-eclipse-temurin-25-alpine AS library-builder

WORKDIR /workspace

COPY library/utility/pom.xml library/utility/pom.xml
COPY library/utility/src library/utility/src
RUN mvn -f library/utility/pom.xml -B -DskipTests clean install

COPY library/security/pom.xml library/security/pom.xml
COPY library/security/src library/security/src
RUN mvn -f library/security/pom.xml -B -DskipTests clean install

# =============================================================================
# Stage 2: Build target Gradle microservice bootJar
# =============================================================================
FROM eclipse-temurin:25-jdk-alpine AS service-builder

ARG SERVICE_DIR
WORKDIR /workspace

# Reuse installed com.banking:utility & com.banking:security from mavenLocal
COPY --from=library-builder /root/.m2 /root/.m2

COPY ${SERVICE_DIR}/gradle ${SERVICE_DIR}/gradle
COPY ${SERVICE_DIR}/gradlew ${SERVICE_DIR}/gradlew
COPY ${SERVICE_DIR}/build.gradle ${SERVICE_DIR}/build.gradle
COPY ${SERVICE_DIR}/settings.gradle ${SERVICE_DIR}/settings.gradle
COPY ${SERVICE_DIR}/src ${SERVICE_DIR}/src

WORKDIR /workspace/${SERVICE_DIR}
RUN chmod +x gradlew && ./gradlew bootJar --no-daemon -x test && \
    JAR_FILE=$(find build/libs -maxdepth 1 -type f -name '*.jar' ! -name '*-plain.jar' | head -n 1) && \
    test -n "$JAR_FILE" && cp "$JAR_FILE" /workspace/app.jar

# =============================================================================
# Stage 3: Minimal hardened Java 25 JRE runtime
# =============================================================================
FROM eclipse-temurin:25-jre-alpine AS runtime

ARG SERVICE_PORT=8080
ENV SERVER_PORT=${SERVICE_PORT}

RUN apk add --no-cache curl && \
    addgroup -S banking && adduser -S banking -G banking

WORKDIR /app
RUN mkdir -p /app/logs /app/key && chown -R banking:banking /app

COPY --from=service-builder --chown=banking:banking /workspace/app.jar /app/app.jar

USER banking

ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"

EXPOSE ${SERVICE_PORT}

HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=5 \
    CMD curl -fsS "http://127.0.0.1:${SERVER_PORT}/actuator/health" || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
