# SaniGest

ERP y sistema administrativo para pymes dominicanas: facturación con NCF, caja, compras, cuentas por cobrar y por pagar y tesorería. Es multiempresa: un usuario puede pertenecer a varias empresas y tener un rol distinto en cada una.

## Contenido del repositorio

| Carpeta | Contenido |
|---|---|
| [SaniGest-Seminario-2/](SaniGest-Seminario-2/) | Backend: microservicios Java 21 / Spring Boot ([README](SaniGest-Seminario-2/README.md)) |
| [sanigest-frontend-seminario/](sanigest-frontend-seminario/) | Frontend: React + TypeScript + Vite ([README](sanigest-frontend-seminario/README.md)) |
| [.github/](.github/) | CI con GitHub Actions ([qué hace cada workflow](SaniGest-Seminario-2/docs/ci.md)) |

## Arquitectura

```
Navegador (React, :3000)
   │  REST + JWT (Keycloak)
   ▼
gateway-service (:8082, WebFlux)
   │  gRPC
   ├──► user-service      (:50052)
   ├──► company-service   (:50051) ──► Kafka ──► notification-service ──► SMTP (Mailpit)
   └──► customer-service  (:50053)

config-service (:8081) · eureka-service (:8761) · Keycloak (:8080) · PostgreSQL 17 (una BD por servicio)
```

- **Keycloak** emite el JWT; cada servicio lo vuelve a validar. Los roles y permisos por empresa viven en company-service (RBAC).
- **gRPC** entre gateway y servicios; **Kafka** para eventos, con outbox (productor) e inbox idempotente (consumidor).
- Las rutas de negocio cuelgan de `/companies/{companyId}/...`.

## Stack tecnológico

| Categoría | Tecnologías |
|---|---|
| Backend | Java 21, Spring Boot, Spring Cloud, Maven |
| Frontend | React, TypeScript, Vite, Redux Toolkit, RTK Query |
| Persistencia | PostgreSQL 17, Spring Data JPA, Hibernate |
| Seguridad | Keycloak, OAuth 2.0, OpenID Connect, JWT, JWKS |
| Comunicación | REST API, gRPC, Apache Kafka |
| Infraestructura | Docker, Docker Compose, Eureka, Config Server |
| Notificaciones | SMTP, Mailpit |
| Pruebas | JUnit, Testcontainers, Vitest, Testing Library |
| Integración continua | GitHub Actions |
| Gestión del proyecto | Jira, Git, GitHub, Figma |

## Puesta en marcha rápida

Requisitos: Docker, Java 21, Maven 3.9+, Node.js 20+.

```bash
# 1. Backend e infraestructura
cd SaniGest-Seminario-2
cp .env.example .env
docker compose up -d

# 2. Frontend (en otra terminal)
cd sanigest-frontend-seminario
cp .env.example .env
npm install
npm run dev          # http://localhost:3000
```

| Servicio | URL |
|---|---|
| Frontend | http://localhost:3000 |
| Gateway (API REST) | http://localhost:8082 |
| Keycloak | http://localhost:8080 |
| Mailpit (correos de desarrollo) | http://localhost:8025 |
| Eureka | http://localhost:8761 |

Antes del primer `docker compose up` hay que rellenar los secretos obligatorios de `.env`. Detalles, contenedores y comandos en la [guía de Docker](SaniGest-Seminario-2/docs/docker.md).

## Documentación

- [Índice de documentación del backend](SaniGest-Seminario-2/docs/README.md): autenticación, RBAC, invitaciones, outbox/inbox, notificaciones, API de clientes y ADR.
- Colección Postman: [docs/SaniGest.postman_collection.json](SaniGest-Seminario-2/docs/SaniGest.postman_collection.json) ([guía](SaniGest-Seminario-2/docs/postman.md)).

## Equipo de desarrollo

**Equipo:** Code4

**Universidad:** Universidad Abierta para Adultos (UAPA)

**Carrera:** Ingeniería en Software

**Asignatura:** Seminario de Proyecto II – ISW-411

| Integrante | Rol |
|---|---|
| José Ángel Graciano Hernández | Líder del proyecto y apoyo frontend |
| Joan Manuel Vásquez Rodríguez | Analista funcional y desarrollador backend |
| Saraí Rodríguez Santos | Diseño UI/UX y desarrollo frontend |
| Ángel Manuel Francis Santana | Calidad, documentación y apoyo backend |

**Facilitador:** Joan Manuel Gregorio Pérez

## Contribuir

- Ramas `feat/<area>`, `fix/<area>`, `docs/<area>`; PR contra `main`. La CI compila y ejecuta las pruebas del backend y el lint del frontend.
- Código, comentarios y endpoints en inglés; mensajes al usuario, documentación y commits en español. Las migraciones ya aplicadas de analytics-service conservan sus comentarios en español: no se modifican.
- No commitear `.env`, `target/`, `node_modules/`, `.maven-cache/` ni secretos.
