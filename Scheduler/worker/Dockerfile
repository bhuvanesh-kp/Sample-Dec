FROM gradle:9.2.1-jdk21 AS build
WORKDIR /workspace

COPY settings.gradle build.gradle ./
COPY common/build.gradle common/build.gradle
COPY api/build.gradle api/build.gradle
COPY scheduler/build.gradle scheduler/build.gradle
COPY worker/build.gradle worker/build.gradle

RUN gradle --no-daemon :worker:dependencies || true

COPY common common
COPY worker worker

RUN gradle --no-daemon :worker:bootJar -x test

FROM eclipse-temurin:21-jre
WORKDIR /app

RUN useradd -r -u 10001 appuser
COPY --from=build /workspace/worker/build/libs/*.jar /app/app.jar

ENV JAVA_OPTS=""
USER appuser
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
