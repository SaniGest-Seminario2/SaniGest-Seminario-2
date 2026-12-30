# Security

Shared configuration for web services that validate OAuth2 JWT tokens. Each service must configure Spring Security's resource server (issuer and/or JWK set URI).

First install `libraries/http-response` and then this library with `mvn install`. Add the Maven dependency `com.sanigest:security:0.1.0-SNAPSHOT` to the service and import `SecurityConfig` in your application with `@Import(SecurityConfig.class)`. This configuration protects every request and disables CSRF; use it only in services where that policy is appropriate.

The only exception: `GET /actuator/health`, `GET /actuator/health/liveness` and `GET /actuator/health/readiness` do not require a JWT, for Docker's health checks and monitoring. They are exact paths and GET only: the rest of Actuator (`/actuator/info`, `/actuator/env`, `/actuator/health/db`...), any other method and all the business endpoints still require a valid JWT. Each service must keep `management.endpoint.health.show-details=never` and `show-components=never` so that those responses reveal no internal details.
