# ===================================================================
# Infoveri Backend Dockerfile (multi-stage)
# Built with the repository root as context:
#   docker build -f deploy/docker/backend.Dockerfile .
# ===================================================================

# -------------------------------------------------------------------
# Build stage: pinned JDK 21. Resolve dependencies first (cache layer),
# then compile and package.
# -------------------------------------------------------------------
FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /build

# Maven wrapper and project descriptor first -> dependency cache layer.
COPY backend/pom.xml .
COPY backend/mvnw .
COPY backend/mvnw.cmd .
COPY backend/.mvn .mvn/
RUN chmod +x ./mvnw
# Resolve and download dependencies without compiling app sources.
RUN ./mvnw -B -DskipTests dependency:go-offline

# Now copy application sources and package.
COPY backend/src src/
RUN ./mvnw -B -DskipTests package

# -------------------------------------------------------------------
# Runtime stage: pinned JRE 21 alpine. Non-root user, health check,
# writable /tmp for staged encrypted uploads.
# -------------------------------------------------------------------
FROM eclipse-temurin:21-jre-alpine AS runtime

# curl for the HEALTHCHECK; removed after? No - keep it tiny, single layer.
RUN apk add --no-cache curl && \
    addgroup -S appgroup && \
    adduser -S appuser -G appgroup && \
    mkdir -p /app /tmp && \
    chown -R appuser:appgroup /app /tmp

WORKDIR /app
# Copy the repackaged fat jar from the build stage.
COPY --from=builder /build/target/dms-backend-*.jar /app/app.jar
RUN chown appuser:appgroup /app/app.jar

USER appuser

EXPOSE 8080

# Encrypted uploads are staged in /tmp before being sent to Supabase.
VOLUME /tmp

ENV JAVA_OPTS="-XX:MaxRAMPercentage=75"

# Actuator health endpoint (public, no auth required).
HEALTHCHECK --interval=30s --timeout=10s --start-period=60s --retries=3 \
  CMD curl -fsS http://localhost:8080/actuator/health || exit 1

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
