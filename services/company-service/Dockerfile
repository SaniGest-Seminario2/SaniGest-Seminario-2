FROM maven:3.9.11-eclipse-temurin-21-alpine AS build
WORKDIR /workspace
COPY libraries/http-response ./libraries/http-response
RUN mvn -B -ntp -f libraries/http-response/pom.xml install -DskipTests
COPY libraries/security ./libraries/security
RUN mvn -B -ntp -f libraries/security/pom.xml install -DskipTests
WORKDIR /workspace/services/company-service
COPY services/company-service/pom.xml ./
RUN mvn -B -ntp dependency:go-offline
COPY services/company-service/src ./src
RUN mvn -B -ntp package -DskipTests

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S sanigest && adduser -S -G sanigest -u 10001 sanigest
WORKDIR /app
COPY --from=build --chown=sanigest:sanigest /workspace/services/company-service/target/company-service-0.1.0-SNAPSHOT.jar application.jar
USER 10001:10001
EXPOSE 8083
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/application.jar"]
