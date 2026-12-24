# One image recipe for all services. The jar is built by Gradle on the host first (fast, cached):
#   ./gradlew bootJar
#   docker build -f deploy/docker/Dockerfile -t bms/booking-service:dev services/booking-service/build/libs

# --- Stage 1: unpack the jar. Nothing from this stage except the unpacked files ends up in the image. ---
FROM eclipse-temurin:25-jre-alpine AS unpack
WORKDIR /unpack
COPY *-SNAPSHOT.jar app.jar
# --layers splits what rarely changes (dependencies) from what always changes (our classes), so a rebuild
# only adds a small layer. Running unpacked also avoids Boot's nested-jar loader and its lock, which
# deadlocked booking-service once (docs/load-test-results.md).
RUN java -Djarmode=tools -jar app.jar extract --layers --destination out

# --- Stage 2: the image that runs. ---
FROM eclipse-temurin:25-jre-alpine
WORKDIR /app
COPY --from=unpack /unpack/out/dependencies/ ./
COPY --from=unpack /unpack/out/snapshot-dependencies/ ./
COPY --from=unpack /unpack/out/application/ ./
# Any non-root user works: files are world-readable and nothing is written outside /tmp. OpenShift
# ignores this line and picks a random user id with group 0.
USER 10001:0
# exec: Java replaces the shell as process 1, so it receives Kubernetes' stop signal and shuts down cleanly.
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
