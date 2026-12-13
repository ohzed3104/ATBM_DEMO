FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -DskipTests package
FROM eclipse-temurin:17-jre
WORKDIR /app
RUN mkdir -p /data/blobs && chown 10001:10001 /data/blobs
COPY --from=build /build/target/vault-1.0.0.jar app.jar
USER 10001:10001
ENTRYPOINT ["java", "-jar", "app.jar"]
