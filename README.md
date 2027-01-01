# SaniGest

ERP for Dominican small and medium-sized businesses: invoicing with tax receipt numbers (NCF), cash register, inventory, purchases,
accounts receivable and payable, and treasury. It is multi-company: a user can belong to several companies and have a different role in
each one.

## What is in this repository

| Folder | Content |
|---|---|
| [SaniGest-Seminario-2/](SaniGest-Seminario-2/) | Backend: Java 21 / Spring Boot microservices, and three in Python ([README](SaniGest-Seminario-2/README.md)) |
| [sanigest-frontend-seminario/](sanigest-frontend-seminario/) | Frontend: React + TypeScript + Vite ([README](sanigest-frontend-seminario/README.md)) |
| [.github/](.github/) | CI/CD with GitHub Actions: each workflow says at the top what it is for |
| [TODO.md](TODO.md) | Work plan, decisions already made and definition of done |
| [CLAUDE.md](CLAUDE.md) | Rules of architecture, names and organization, for people and agents |

## Architecture

Every service of `compose.yml`. Solid arrows are direct calls; dotted ones are Kafka events.

```mermaid
flowchart TB
    browser["Browser<br/>React, :3000"]
    gateway["gateway-service<br/>REST API, :8082"]
    browser -->|REST + JWT| gateway
    browser -->|sign-in| keycloak

    subgraph identity["Identity"]
        keycloak["keycloak :8080<br/>keycloak-db"]
        provisioner["keycloak-provisioner<br/>runs once"]
        provisioner --> keycloak
    end

    subgraph business["Business services, each with its own database"]
        user["user-service<br/>user-db"]
        company["company-service<br/>company-db"]
        customer["customer-service<br/>customer-db"]
        purchasing["purchasing-service<br/>purchasing-db"]
        catalog["catalog-service<br/>catalog-db"]
        billing["billing-service<br/>billing-db"]
    end

    subgraph support["Support services"]
        analytics["analytics-service<br/>analytics-db"]
        assistant["assistant-service<br/>no database"]
        document["document-service<br/>no database"]
        notification["notification-service<br/>notification-db"]
    end

    subgraph infrastructure["Infrastructure"]
        config["config-service :8081"]
        redis["redis"]
        kafka["kafka<br/>kafka-init creates the topics"]
        mailpit["mailpit :8025<br/>development emails"]
    end

    gateway -->|gRPC| business
    gateway -->|gRPC| analytics & assistant & document
    gateway --> redis
    assistant -->|gRPC, read-only| company & customer & catalog & billing
    assistant -->|gRPC| analytics
    business -->|cache| redis
    business <-.->|events| kafka
    kafka -.-> analytics & notification
    notification -->|SMTP| mailpit
    keycloak -->|SMTP| mailpit
```

Left out of the drawing so that it can be read:

- The business services also call each other by gRPC. All of them ask company-service for permissions and user-service for the user.
- The gateway, the business services and notification-service read their configuration from config-service when they start.
- analytics-service also asks company-service for permissions.
- user-service and customer-service do not use Kafka, and user-service does not use Redis.
- On a laptop, `compose.override.yml` adds `dev-seed`, which creates the demo company through the gateway.

The main ideas:

- **Keycloak** issues the JWT, and each service validates it again. Roles and permissions by company live in company-service.
- **gRPC** when the answer is needed now; **Kafka** when it can wait, with an outbox in the producer and a consumer that ignores repeated
  events.
- Business routes hang from `/companies/{companyId}/...`.

## Technology

| Category | Technologies |
|---|---|
| Backend | Java 21, Spring Boot, Spring Cloud, Maven; Python and FastAPI for analytics, assistant and documents |
| Frontend | React, TypeScript, Vite, Redux Toolkit, RTK Query |
| Data | PostgreSQL 17, Spring Data JPA, Hibernate, Flyway, Redis |
| Security | Keycloak, OAuth 2.0, OpenID Connect, JWT, JWKS |
| Communication | REST, gRPC, Apache Kafka |
| Infrastructure | Docker, Docker Compose, Spring Cloud Config, Terraform |
| Emails | SMTP, Mailpit |
| Tests | JUnit, Testcontainers, pytest, Vitest, Testing Library, Playwright, JMeter |
| Continuous integration | GitHub Actions |
| Project management | Jira, Git, GitHub, Figma |

## Quick start

You need Docker and Node.js 22. Java 21 and Maven 3.9 or later are only needed to change the backend.

**1. Backend.** Create the `.env` file:

```bash
cd SaniGest-Seminario-2
cp .env.example .env
```

Open `.env` and give a value to everything that is empty or starts with `set-a-password`. The file says how to generate each one.
`ANTHROPIC_API_KEY` can stay empty: the assistant is then shown as not available. Then start the services. The first time takes several
minutes, because it builds the images:

```bash
docker compose up -d
```

**2. Frontend.** In another terminal, from the root of the repository:

```bash
cd sanigest-frontend-seminario
cp .env.example .env
npm install
npm run dev
```

**3. Sign in** at http://localhost:3000 with the demo user, `demo@sanigest.local`. Its password is `DEV_SEED_PASSWORD`, in
`SaniGest-Seminario-2/compose.override.yml`.

| Service | Address |
|---|---|
| Frontend | http://localhost:3000 |
| Gateway (REST API) | http://localhost:8082 |
| Keycloak | http://localhost:8080 |
| Mailpit (development emails) | http://localhost:8025 |

## Documentation

- [Backend](SaniGest-Seminario-2/README.md) and [frontend](sanigest-frontend-seminario/README.md): structure, ports, commands and how to
  do the usual changes.
- REST API: [openapi.json](SaniGest-Seminario-2/services/gateway-service/openapi.json).
- Permissions by role:
  [CompanyRolePermissions.java](SaniGest-Seminario-2/services/company-service/src/main/java/com/sanigest/company/policy/CompanyRolePermissions.java).

## Contributing

- One branch per topic (`feat/`, `fix/`, `refactor/`, `chore/`) and a pull request to `main`. CI compiles and tests what changed.
- The rules of architecture, names and organization are in [CLAUDE.md](CLAUDE.md).
- Code, comments, tests, commits and `.md` files are in English; what a user sees, in their language. The applied migrations of
  analytics-service keep their comments in Spanish: they are not edited.
- Do not commit `.env`, `target/`, `node_modules/`, `.maven-cache/` or secrets.

## Team

**Team:** Code4

**University:** Universidad Abierta para Adultos (UAPA)

**Degree:** Software Engineering

**Course:** Seminario de Proyecto II – ISW-411

| Member | Role |
|---|---|
| José Ángel Graciano Hernández | Project lead and frontend support |
| Joan Manuel Vásquez Rodríguez | Functional analyst and backend developer |
| Saraí Rodríguez Santos | UI/UX design and frontend development |
| Ángel Manuel Francis Santana | Quality, documentation and backend support |

**Instructor:** Joan Manuel Gregorio Pérez
