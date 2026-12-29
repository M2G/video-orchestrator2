# ---- Build stage ----
FROM maven:3.9-eclipse-temurin-25 AS build

WORKDIR /app

# dépendances d'abord : cette couche reste en cache tant que pom.xml ne change pas
COPY pom.xml .
RUN mvn -B -ntp dependency:go-offline

COPY src ./src
RUN mvn -B -ntp package -DskipTests

# ---- Runtime stage ----
FROM eclipse-temurin:25-jre

WORKDIR /app
COPY --from=build /app/target/*.jar app.jar

# 8080 : API ; 9091 : Actuator / Prometheus (ne pas publier)
EXPOSE 8080 9091
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
