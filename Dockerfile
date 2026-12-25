# Build the Spring Boot backend, then run it on a small Java 17 image (used by Render)
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY maven-settings.xml pom.xml ./
COPY src ./src
# retry downloads a few times so a brief network hiccup doesn't fail the build
RUN for i in 1 2 3; do \
      mvn -B -s maven-settings.xml -DskipTests \
          -Dmaven.wagon.http.retryHandler.count=5 \
          -Dmaven.wagon.httpconnectionManager.ttlSeconds=25 \
          package && break; \
      echo "Build attempt $i failed, retrying in 15s"; sleep 15; \
    done && ls target/*.jar

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/target/*.jar app.jar
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
EXPOSE 8080
CMD ["java", "-jar", "app.jar"]
