FROM maven:3.9.11-eclipse-temurin-21 AS build

WORKDIR /workspace

COPY libraries/http-response ./libraries/http-response
RUN mvn -B -ntp -f libraries/http-response/pom.xml install -DskipTests

COPY libraries/errors ./libraries/errors
RUN mvn -B -ntp -f libraries/errors/pom.xml install -DskipTests

COPY libraries/security ./libraries/security
RUN mvn -B -ntp -f libraries/security/pom.xml install -DskipTests

COPY libraries/company-contract ./libraries/company-contract
RUN mvn -B -ntp -f libraries/company-contract/pom.xml install -DskipTests

COPY libraries/user-contract ./libraries/user-contract
RUN mvn -B -ntp -f libraries/user-contract/pom.xml install -DskipTests

COPY libraries/validation ./libraries/validation
RUN mvn -B -ntp -f libraries/validation/pom.xml install -DskipTests

COPY libraries/customer-contract ./libraries/customer-contract
RUN mvn -B -ntp -f libraries/customer-contract/pom.xml install -DskipTests

COPY libraries/purchasing-contract ./libraries/purchasing-contract
RUN mvn -B -ntp -f libraries/purchasing-contract/pom.xml install -DskipTests

COPY libraries/catalog-contract ./libraries/catalog-contract
RUN mvn -B -ntp -f libraries/catalog-contract/pom.xml install -DskipTests

COPY libraries/billing-contract ./libraries/billing-contract
RUN mvn -B -ntp -f libraries/billing-contract/pom.xml install -DskipTests
COPY libraries/analytics-contract ./libraries/analytics-contract
RUN mvn -B -ntp -f libraries/analytics-contract/pom.xml install -DskipTests
COPY libraries/assistant-contract ./libraries/assistant-contract
RUN mvn -B -ntp -f libraries/assistant-contract/pom.xml install -DskipTests
COPY libraries/document-contract ./libraries/document-contract
RUN mvn -B -ntp -f libraries/document-contract/pom.xml install -DskipTests

COPY libraries/grpc-communication ./libraries/grpc-communication
RUN mvn -B -ntp -f libraries/grpc-communication/pom.xml install -DskipTests

COPY libraries/cache ./libraries/cache
RUN mvn -B -ntp -f libraries/cache/pom.xml install -DskipTests
COPY libraries/authorization ./libraries/authorization
RUN mvn -B -ntp -f libraries/authorization/pom.xml install -DskipTests
COPY libraries/paging ./libraries/paging
RUN mvn -B -ntp -f libraries/paging/pom.xml install -DskipTests

COPY libraries/kafka-messaging ./libraries/kafka-messaging
RUN mvn -B -ntp -f libraries/kafka-messaging/pom.xml install -DskipTests

COPY libraries/inventory-event-contract ./libraries/inventory-event-contract
RUN mvn -B -ntp -f libraries/inventory-event-contract/pom.xml install -DskipTests
COPY libraries/billing-event-contract ./libraries/billing-event-contract
RUN mvn -B -ntp -f libraries/billing-event-contract/pom.xml install -DskipTests
COPY libraries/purchasing-event-contract ./libraries/purchasing-event-contract
RUN mvn -B -ntp -f libraries/purchasing-event-contract/pom.xml install -DskipTests

COPY libraries/audit-event-contract ./libraries/audit-event-contract
RUN mvn -B -ntp -f libraries/audit-event-contract/pom.xml install -DskipTests
COPY libraries/outbox ./libraries/outbox
RUN mvn -B -ntp -f libraries/outbox/pom.xml install -DskipTests

COPY libraries/architecture-rules ./libraries/architecture-rules
RUN mvn -B -ntp -f libraries/architecture-rules/pom.xml install -DskipTests

WORKDIR /workspace/services/billing-service

COPY services/billing-service/pom.xml ./
RUN mvn -B -ntp dependency:go-offline

COPY services/billing-service/src ./src
RUN mvn -B -ntp package -DskipTests

FROM eclipse-temurin:21-jre-alpine

RUN addgroup -S sanigest && \
    adduser -S -G sanigest -u 10001 sanigest

WORKDIR /app

COPY --from=build --chown=sanigest:sanigest \
    /workspace/services/billing-service/target/billing-service-0.1.0-SNAPSHOT.jar \
    application.jar

USER 10001:10001

EXPOSE 8089 50056

# Half of the limit: metaspace, threads and code need as much again (README, "Memory of each container").
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=50.0", "-jar", "/app/application.jar"]