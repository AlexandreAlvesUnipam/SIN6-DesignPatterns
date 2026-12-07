# Etapa 1: compila o projeto com Maven
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q dependency:go-offline
COPY src ./src
RUN mvn -q package -DskipTests

# Etapa 2: imagem leve só com o Java para rodar
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /src/target/lab-rabbitmq.jar app.jar
