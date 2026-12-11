# syntax=docker/dockerfile:1

FROM eclipse-temurin:17-jdk AS build
WORKDIR /workspace

COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN chmod +x mvnw && ./mvnw -B dependency:go-offline

COPY src src
RUN ./mvnw -B clean package

FROM eclipse-temurin:17-jre
WORKDIR /app

RUN useradd --system --create-home appuser
COPY --from=build /workspace/target/outagesense-*.jar /app/app.jar
RUN mkdir -p /app/logs && chown -R appuser:appuser /app

USER appuser
EXPOSE 8080

# Pass GEMINI_API_KEY at runtime: docker run -e GEMINI_API_KEY=... -p 8080:8080 outagesense
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
