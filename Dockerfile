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

# utilisateur sans privilèges (uid fixe : pratique pour les droits des dossiers montés sous Linux)
RUN groupadd --system --gid 10001 app && useradd --system --uid 10001 --gid app --no-create-home app

COPY --from=build --chown=app:app /app/target/*.jar app.jar
USER app

# par défaut la JVM n'utilise que 25 % de la mémoire du conteneur pour son tas
# ExitOnOutOfMemoryError : la JVM s'arrête (le conteneur redémarre) au lieu de rester à moitié en vie.
# UseCompactObjectHeaders (Java 25) : en-têtes d'objets plus petits, un peu moins de mémoire.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -XX:+UseCompactObjectHeaders"

# 8080 : API ; 9091 : Actuator / Prometheus (ne pas publier)
EXPOSE 8080 9091
# "exec" : la JVM reçoit SIGTERM (arrêt propre) ; JAVA_OPTS se surcharge depuis le compose
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
