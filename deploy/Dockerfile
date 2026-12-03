# syntax=docker/dockerfile:1
# RWX: JVM + Spring AOT + serial GC with a heap cap + heap given back after a collection, on a jlink-minimized Java runtime
# (same recipe as the skills image, without its extra caps; numbers: docs/footprint.md).
# Build: docker build -f deploy/Dockerfile --secret id=npm_token,env=NODE_AUTH_TOKEN .
FROM node:24-alpine AS frontend-build
WORKDIR /app
COPY api/ api/
COPY frontend/ frontend/
WORKDIR /app/frontend
# .npmrc (legacy-peer-deps, @davydov-vyacheslav registry) is read from frontend/;
# the token is a build secret (docker build --secret id=npm_token), read only for this
# command, so it reaches neither a layer nor the image history
RUN --mount=type=cache,target=/root/.npm \
    --mount=type=secret,id=npm_token \
    NODE_AUTH_TOKEN="$(cat /run/secrets/npm_token 2>/dev/null || true)" npm ci
ARG APP_VERSION=dev
RUN VITE_APP_VERSION=$APP_VERSION npm run build

FROM gradle:9.9.1-jdk25 AS backend-build
WORKDIR /src
COPY backend/ backend/
COPY api/ api/
COPY --from=frontend-build /app/frontend/dist /frontend-dist
WORKDIR /src/backend
ARG APP_VERSION=dev
ARG GIT_SHA=unknown
# bootJar runs processAot (management.server.port=8081 is passed to it in build.gradle.kts) and packs the AOT output;
# the wrapper pins the Gradle version, the image only supplies JDK 25
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew bootJar -PfrontendDist=/frontend-dist -PappVersion=$APP_VERSION -PgitSha=$GIT_SHA --no-daemon

# jlink must run on a musl JDK to match the alpine runtime stage.
FROM eclipse-temurin:25-jdk-alpine AS jlink
COPY --from=backend-build /src/backend/build/libs/rwx.jar /app.jar
# module list: what jdeps finds in the app and its libraries, plus the modules that are loaded reflectively;
# a gap shows as NoClassDefFoundError at a feature's first use, not at startup
RUN java -Djarmode=tools -jar /app.jar extract --destination /x >/dev/null && \
    MODS=$(jdeps --ignore-missing-deps --multi-release 25 --print-module-deps --class-path '/x/lib/*' /x/app.jar) && \
    echo "jdeps modules: $MODS" && \
    jlink --add-modules "$MODS,jdk.crypto.ec,jdk.unsupported,java.management,java.naming,java.sql,java.xml,java.logging,java.security.jgss,java.instrument,jdk.zipfs" \
          --strip-debug --no-man-pages --no-header-files --compress=zip-6 --output /jre

FROM alpine:3
ARG APP_VERSION=dev
ARG GIT_SHA=unknown
# "created" is added by docker/metadata-action in CI
LABEL org.opencontainers.image.source="https://github.com/davydov-vyacheslav/javanix-rwx" \
      org.opencontainers.image.version=$APP_VERSION \
      org.opencontainers.image.revision=$GIT_SHA
# numeric uid: the chart sets runAsNonRoot, which the kubelet can only verify for a number
RUN addgroup -S rwx && adduser -S -u 10001 rwx -G rwx && apk upgrade --no-cache && apk add --no-cache zlib
COPY --from=jlink /jre /opt/jre
COPY --from=jlink /app.jar /app/rwx.jar
WORKDIR /app
USER 10001
# The three levers, in order of effect: Spring AOT (-Dspring.aot.enabled, the AOT output is in the jar), the serial collector with
# a heap cap (live set about 30 to 38 MB on the public endpoints, so the floor of 96m would do; 128m is kept as headroom for the
# authenticated paths that were not measured: caches, provider clients), and the two heap-free ratios, which let the collector give
# heap back after a collection. -Xss512k as in the skills image. ExitOnOutOfMemoryError ends the container on an OOM so that
# Kubernetes restarts it. This is the only place of the flags; the chart value javaOpts replaces the whole variable.
ENV JAVA_TOOL_OPTIONS="-Dspring.aot.enabled=true -XX:+UseSerialGC -Xmx128m -Xss512k -XX:MinHeapFreeRatio=10 -XX:MaxHeapFreeRatio=20 -XX:+ExitOnOutOfMemoryError"
# AOT decides at build time that the management server exists; without a port at runtime the app fails to start.
# The chart sets the same value; this keeps a bare `docker run` working.
ENV MANAGEMENT_SERVER_PORT=8081
EXPOSE 8080 8081
ENTRYPOINT ["/opt/jre/bin/java", "-jar", "/app/rwx.jar"]
