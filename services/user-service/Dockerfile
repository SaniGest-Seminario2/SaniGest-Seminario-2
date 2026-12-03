FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /workspace
WORKDIR /workspace/services/user-service
COPY services/user-service/pom.xml ./
RUN mvn -B -ntp dependency:go-offline
COPY services/user-service/src ./src
RUN mvn -B -ntp package -DskipTests

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S sanigest && adduser -S -G sanigest -u 10001 sanigest
WORKDIR /app
COPY --from=build --chown=sanigest:sanigest /workspace/services/user-service/target/user-service-0.1.0-SNAPSHOT.jar application.jar
USER 10001:10001
EXPOSE 8084
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/application.jar"]
