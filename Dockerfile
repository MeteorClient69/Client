# --- Build: Plugin und Lizenz-Server bauen ---
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY . .
RUN chmod +x gradlew && ./gradlew --no-daemon :license-server:jar

# --- Laufzeit ---
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /src/license-server/build/libs/AntiXray-LicenseServer-*.jar /app/license-server.jar
ENV DATA_DIR=/data
RUN mkdir -p /data
EXPOSE 8080
CMD ["java", "-Xmx256m", "-jar", "/app/license-server.jar"]
