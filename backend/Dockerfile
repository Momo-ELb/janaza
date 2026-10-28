FROM docker.io/library/eclipse-temurin:25-jdk AS build
WORKDIR /workspace
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle gradle
COPY src src
# Tests need Testcontainers and run in CI, not during the image build.
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew --no-daemon bootJar -x test \
    && java -Djarmode=tools -jar build/libs/app.jar extract --layers --launcher --destination extracted

FROM docker.io/library/eclipse-temurin:25-jre
RUN useradd --system --uid 10001 janaza
WORKDIR /app
COPY --from=build /workspace/extracted/dependencies/ ./
COPY --from=build /workspace/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/extracted/application/ ./
USER janaza
# Inside the container the backend listens on 8080, as StageKamp's does; Compose publishes it on the host port
# BACKEND_PORT (8081 by default, so that both stacks run side by side). Outside a container it listens on BACKEND_PORT.
ENV SERVER_PORT=8080
EXPOSE 8080
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
