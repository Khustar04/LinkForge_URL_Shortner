FROM eclipse-temurin:21-jdk-jammy@sha256:22f88be5b263ffcbe2e2d70eeea13478a6010736146194f0bfb7f68d91d5bbf1 AS build
WORKDIR /build
COPY .mvn/wrapper/maven-wrapper.properties .mvn/wrapper/
COPY pom.xml mvnw ./
RUN sed -i 's/\r$//' mvnw && chmod 755 mvnw
RUN --mount=type=cache,target=/root/.m2,sharing=locked ./mvnw -B -ntp validate
COPY src/main/ src/main/
RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    ./mvnw -B -ntp -Dmaven.test.skip=true package && \
    cp target/linkforge-*.jar /build/app.jar

FROM eclipse-temurin:21-jre-jammy@sha256:c49679030e6d840bd2ec87f6f0fe4bef44f788db4b80128c2b09f71563aa1a7f
RUN command -v curl && groupadd --gid 10001 linkforge && \
    useradd --uid 10001 --gid linkforge --no-create-home --shell /usr/sbin/nologin linkforge
WORKDIR /app
COPY --from=build /build/app.jar ./app.jar
USER 10001:10001
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=4s --start-period=60s --retries=5 \
    CMD curl -fsS --max-time 3 http://127.0.0.1:8080/api/v1/health > /dev/null || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
