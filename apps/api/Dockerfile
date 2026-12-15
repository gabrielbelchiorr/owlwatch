FROM maven:3.10.0-eclipse-temurin-27 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -B -ntp dependency:go-offline
COPY src src
RUN mvn -B -ntp -DskipTests package

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S owlwatch && adduser -S owlwatch -G owlwatch
WORKDIR /app
COPY --from=build --chown=owlwatch:owlwatch /app/target/owlwatch-api-0.1.0-SNAPSHOT.jar app.jar
USER owlwatch
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
