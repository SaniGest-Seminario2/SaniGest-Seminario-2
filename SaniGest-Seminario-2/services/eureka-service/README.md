# Eureka Service

Standalone Eureka service registry, configured to run without other nodes or a configuration server.

```sh
mvn -f services/eureka-service/pom.xml test
docker compose up --build -d eureka-service
```

The dashboard is available at http://localhost:8761 and the registry at `http://localhost:8761/eureka/`. To change the published port, define `EUREKA_PORT` before running Compose. Containers on the same Docker network can use `http://eureka-service:8761/eureka/` as the registry URL.

This service does not register the other services automatically; each client must be configured separately. Eureka keeps its configuration local and can start independently of Config Server.
