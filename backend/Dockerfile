FROM gradle:9.3.0-jdk17 AS build
WORKDIR /app
COPY . .
# The builder already ships the same version as gradle-wrapper.properties.
RUN gradle clean test bootJar --no-daemon --max-workers=2 --console=plain \
    && find /app/build/libs -maxdepth 1 -name 'melltok-backend-*.jar' ! -name '*-plain.jar' -exec cp {} /app/app.jar \;

FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
COPY --from=build /app/app.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
