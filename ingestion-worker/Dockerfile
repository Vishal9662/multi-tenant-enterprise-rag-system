FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY . .
RUN mvn -pl ingestion-worker -am -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /workspace/ingestion-worker/target/ingestion-worker-*.jar /app/ingestion-worker.jar
ENTRYPOINT ["java", "-jar", "/app/ingestion-worker.jar"]
