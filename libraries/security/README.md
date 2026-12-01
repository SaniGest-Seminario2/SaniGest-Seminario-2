# Security

Configuración compartida para servicios web que validan tokens JWT de OAuth2. Requiere configurar el resource server de Spring Security (issuer y/o JWK set URI) en cada servicio.

Instale primero `libraries/http-response` y después esta librería con `mvn install`. Agregue la dependencia Maven `com.sanigest:security:0.1.0-SNAPSHOT` al servicio e importe `SecurityConfig` en su aplicación con `@Import(SecurityConfig.class)`. Esta configuración protege todas las solicitudes y desactiva CSRF; úsela únicamente en servicios para los que esa política sea apropiada.
