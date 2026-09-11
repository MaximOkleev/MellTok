FROM gradle:8.10.2-jdk21 AS build
WORKDIR /app
COPY . .
RUN chmod +x gradlew && ./gradlew test bootJar --no-daemon --console=plain \
    && find /app/build/libs -maxdepth 1 -name '*.jar' ! -name '*-plain.jar' -exec cp {} /app/app.jar \;

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY --from=build /app/app.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
