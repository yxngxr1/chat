FROM eclipse-temurin:21-jdk AS wrapper
WORKDIR /app
COPY gradlew ./
COPY gradle/ gradle/
RUN sh gradlew --version

FROM wrapper AS build
COPY gradle.lockfile build.gradle.kts settings.gradle.kts ./
COPY src/main/ src/main/
RUN sh gradlew --no-daemon bootJar

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY --from=build /app/build/libs/gateway.jar app.jar
USER 10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
