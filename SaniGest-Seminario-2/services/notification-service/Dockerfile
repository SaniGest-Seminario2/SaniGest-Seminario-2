FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /workspace
# Internal libraries that Notification Service consumes, in dependency order.
COPY libraries/validation ./libraries/validation
RUN mvn -B -ntp -f libraries/validation/pom.xml install -DskipTests
COPY libraries/kafka-messaging ./libraries/kafka-messaging
RUN mvn -B -ntp -f libraries/kafka-messaging/pom.xml install -DskipTests
COPY libraries/company-event-contract ./libraries/company-event-contract
RUN mvn -B -ntp -f libraries/company-event-contract/pom.xml install -DskipTests
COPY libraries/billing-event-contract ./libraries/billing-event-contract
RUN mvn -B -ntp -f libraries/billing-event-contract/pom.xml install -DskipTests
COPY libraries/architecture-rules ./libraries/architecture-rules
RUN mvn -B -ntp -f libraries/architecture-rules/pom.xml install -DskipTests

WORKDIR /workspace/services/notification-service
COPY services/notification-service/pom.xml ./
RUN mvn -B -ntp dependency:go-offline
COPY services/notification-service/src ./src
RUN mvn -B -ntp package -DskipTests

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S sanigest && adduser -S -G sanigest -u 10001 sanigest
WORKDIR /app
COPY --from=build --chown=sanigest:sanigest /workspace/services/notification-service/target/notification-service-0.1.0-SNAPSHOT.jar application.jar
USER 10001:10001
# Internal HTTP only (Actuator). It is not published to the host in compose.yml.
EXPOSE 8085
# Half of the limit: metaspace, threads and code need as much again (README, "Memory of each container").
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=50.0", "-jar", "/app/application.jar"]
