FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace

COPY gradlew gradlew
COPY gradle gradle
COPY settings.gradle build.gradle ./
COPY common/build.gradle common/build.gradle
COPY api/build.gradle api/build.gradle
COPY scheduler/build.gradle scheduler/build.gradle
COPY worker/build.gradle worker/build.gradle

RUN chmod +x gradlew && ./gradlew --no-daemon :worker:dependencies || true

COPY common common
COPY worker worker

RUN ./gradlew --no-daemon :worker:bootJar -x test

FROM eclipse-temurin:21-jre
WORKDIR /app

RUN useradd -r -u 10001 appuser
COPY --from=build /workspace/worker/build/libs/*.jar /app/app.jar

ENV JAVA_OPTS=""
USER appuser
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
