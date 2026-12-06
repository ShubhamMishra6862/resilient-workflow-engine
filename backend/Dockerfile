# Multi-stage Dockerfile for FlowLab Backend
FROM maven:3.9.9-eclipse-temurin-21 AS builder
WORKDIR /app

# Copy maven wrapper & pom
COPY pom.xml .
# Copy source
COPY src ./src

# Build jar without tests for quick container build
# Maven is pre-installed in the maven: builder image (Debian-based, no apk)
RUN mvn clean package -DskipTests

# Runtime stage
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

COPY --from=builder /app/target/workflow-engine-1.0.0.jar app.jar

ENV SPRING_PROFILES_ACTIVE=postgres
EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]
