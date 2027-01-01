FROM maven:3.9.11-eclipse-temurin-21-alpine AS build
WORKDIR /workspace
COPY pom.xml ./
RUN mvn -B -ntp dependency:go-offline
COPY src ./src
RUN mvn -B -ntp package -DskipTests

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S sanigest && adduser -S -G sanigest -u 10001 sanigest
WORKDIR /app
COPY --from=build --chown=sanigest:sanigest /workspace/target/config-service-0.1.0-SNAPSHOT.jar application.jar
USER 10001:10001
EXPOSE 8081
# Half of the limit: metaspace, threads and code need as much again (README, "Memory of each container").
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=50.0", "-jar", "/app/application.jar"]