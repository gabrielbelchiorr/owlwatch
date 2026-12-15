FROM maven:3.9.12-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
# .mvn/maven.config aumenta as novas tentativas quando o Maven Central responde 429 (limite de requisições).
COPY .mvn/maven.config .mvn/maven.config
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
