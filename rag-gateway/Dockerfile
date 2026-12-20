FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY . .
RUN mvn -pl rag-gateway -am -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /workspace/rag-gateway/target/rag-gateway-*.jar /app/rag-gateway.jar
ENTRYPOINT ["java", "-jar", "/app/rag-gateway.jar"]
