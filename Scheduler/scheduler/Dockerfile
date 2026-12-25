FROM gradle:9.2.1-jdk21 AS build
WORKDIR /workspace

COPY settings.gradle build.gradle ./
COPY common/build.gradle common/build.gradle
COPY api/build.gradle api/build.gradle
COPY scheduler/build.gradle scheduler/build.gradle
COPY worker/build.gradle worker/build.gradle

COPY common common
COPY scheduler scheduler

RUN gradle --no-daemon :scheduler:bootJar -x test

FROM eclipse-temurin:21-jre
WORKDIR /app

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && useradd -r -u 10001 appuser

COPY --from=build /workspace/scheduler/build/libs/*.jar /app/app.jar

ENV JAVA_OPTS=""
EXPOSE 9090
USER appuser
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
