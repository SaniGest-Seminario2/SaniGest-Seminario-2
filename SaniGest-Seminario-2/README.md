# SaniGest — Backend

Microservicios Java 21 + Spring Boot 4.1 + Spring Cloud 2025.1, organizados como proyecto Maven multimódulo.

## Módulos

```
libraries/
  http-response        ApiResponse (formato común de respuesta)
  errors               ErrorCode, ServiceException, ErrorMapper (gRPC ⇄ HTTP)
  validation           @ValidEmail, @ValidCurrency, ValidationErrors, DominicanTaxId (RNC/cédula)
  security             Configuración JWT HTTP e interceptores gRPC
  grpc-communication   Clientes y servidor gRPC
  kafka-messaging      MessagingService
  *-contract           Contratos proto gRPC (company, user, customer, purchasing, catalog, billing)
  company-event-contract  Eventos Kafka y cifrado de tokens de invitación
services/
  config-service       Configuración centralizada (lee config-data/)
  eureka-service       Descubrimiento de servicios
  gateway-service      API REST pública → gRPC
  user-service         Usuarios e identidad interna
  company-service      Empresas, membresías, roles, invitaciones, outbox
  customer-service     Clientes
  purchasing-service   Compras: proveedores
  catalog-service      Catálogo: productos y servicios
  billing-service      Facturación: facturas de venta y NCF
  notification-service Correos (inbox Kafka + envío SMTP)
config-data/           YAML de cada servicio
infrastructure/        Realm de Keycloak
docs/                  Documentación de diseño
```

## Puertos

| Componente | HTTP | gRPC |
|---|---|---|
| gateway | 8082 | — |
| company-service | 8083 | 50051 |
| user-service | 8084 | 50052 |
| notification-service | 8085 | — |
| customer-service | 8086 | 50053 |
| purchasing-service | 8087 | 50054 |
| catalog-service | 8088 | 50055 |
| billing-service | 8089 | 50056 |
| config / eureka | 8081 / 8761 | — |
| Keycloak / Mailpit / Kafka | 8080 / 8025 (SMTP 1025) / 9092 | — |

## Comandos

```bash
cp .env.example .env                           # rellenar los secretos
docker compose up -d                           # infraestructura + servicios
mvn -q install -DskipTests                     # compilar todo
mvn -pl services/company-service -am test      # tests de un servicio (requiere Docker: Testcontainers)
mvn -pl services/company-service test -Dtest=CompanyServiceTest
```

Guía completa del entorno con Docker: [docs/docker.md](docs/docker.md).

## Documentación

Ver el [índice de docs/](docs/README.md).
