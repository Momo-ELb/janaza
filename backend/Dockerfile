# Built from the repository root (M2-12 spec, section 1): the jar embeds content/ (processResources copies
# ../content/checklists, directory and the schemas), so that an image carries the content of its commit and a rollback
# re-imports its own. The root .dockerignore sends only backend/ (without its build outputs) and those content folders.
#   infra/bootstrap.sh, or by hand from the repository root:
#   podman build -f backend/Dockerfile --build-arg GIT_COMMIT="$(git rev-parse HEAD)" .
FROM docker.io/library/eclipse-temurin:25-jdk AS build
WORKDIR /workspace/backend
COPY backend/gradlew backend/settings.gradle.kts backend/build.gradle.kts backend/gradle.properties ./
COPY backend/gradle gradle
COPY backend/src src
COPY content /workspace/content
# Tests need Testcontainers and run in CI, not during the image build.
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew --no-daemon bootJar -x test \
    && java -Djarmode=tools -jar build/libs/app.jar extract --layers --launcher --destination extracted

FROM docker.io/library/eclipse-temurin:25-jre
RUN useradd --system --uid 10001 janaza
WORKDIR /app
COPY --from=build /workspace/backend/extracted/dependencies/ ./
COPY --from=build /workspace/backend/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/backend/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/backend/extracted/application/ ./
USER janaza
# Inside the container the backend listens on 8080, as StageKamp's does; Compose publishes it on the host port
# BACKEND_PORT (8081 by default, so that both stacks run side by side). Outside a container it listens on BACKEND_PORT.
ENV SERVER_PORT=8080
EXPOSE 8080
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
# Commit of the sources, recorded by the content import (janaza.content.git-commit, content_import.git_commit). Baked
# into the image, never passed at run time: a rollback to an older image records that image's commit. Empty when the
# build gets no GIT_COMMIT (the import then records NULL). Last, so that a new commit rebuilds only these layers.
ARG GIT_COMMIT
# Refuses a value that content_import.git_commit would reject (CHECK ^[0-9a-f]{7,40}$). This RUN also keys the cache on
# the value: buildah (Podman) records ARG and ENV without it, and would otherwise reuse the ENV layer of another commit.
RUN if [ -n "$GIT_COMMIT" ] && ! printf '%s\n' "$GIT_COMMIT" | grep -Eqx '[0-9a-f]{7,40}'; then \
        echo "GIT_COMMIT must be empty or a commit id of 7 to 40 lowercase hexadecimal digits" >&2; exit 1; \
    fi
ENV GIT_COMMIT=$GIT_COMMIT
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
