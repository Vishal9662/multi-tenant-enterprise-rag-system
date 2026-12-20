FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY . .
RUN mvn -pl rag-service -am -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /workspace/rag-service/target/rag-service-*-exec.jar /app/rag-service.jar
ENTRYPOINT ["java", "-jar", "/app/rag-service.jar"]
