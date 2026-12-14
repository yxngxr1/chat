FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY gradlew gradle.lockfile build.gradle.kts settings.gradle.kts ./
COPY gradle/ gradle/
COPY src/ src/
RUN sh gradlew --no-daemon bootJar

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY --from=build /app/build/libs/chat.jar app.jar

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
