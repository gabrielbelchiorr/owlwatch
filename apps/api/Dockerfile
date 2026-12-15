FROM maven:3.9.12-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
# O Maven Central às vezes responde 429 (limite de requisições) para runners de CI; tenta de novo antes de falhar.
RUN for i in 1 2 3; do mvn -B -ntp dependency:go-offline && exit 0; echo "Tentativa $i falhou, aguardando..."; sleep 20; done; exit 1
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
