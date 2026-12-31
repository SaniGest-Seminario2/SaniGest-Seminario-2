# Company service

Service to register companies of the authenticated user. It requires Java 21, PostgreSQL, Config Server and a JWT access token issued by Keycloak's `sanigest` realm.

The configuration is in `config-data/company-service.yml`. To run it locally, create the `sanigest_company` database and its user, and set `COMPANY_DB_PASSWORD`. Optionally set `COMPANY_DB_URL`, `COMPANY_DB_USERNAME`, `CONFIG_SERVER_URL`, `KEYCLOAK_ISSUER_URI` and `KEYCLOAK_JWK_SET_URI`. The issuer must match the tokens' `iss` field exactly; the keys URL must be reachable from the service.

With Docker Compose, add `COMPANY_DB_PASSWORD` to the `.env` file and run `docker compose up --build`. Compose creates a separate PostgreSQL database with persistent storage, without publishing company-service's ports on the host. The issuer must match the token's `iss`; the public keys are queried separately through `KEYCLOAK_JWK_SET_URI` on Compose's internal network. If Keycloak's port or public URL changes, adjust `KEYCLOAK_ISSUER_URI` so that it matches the issued tokens.

To run it locally, first install the shared libraries with `mvn install`, in this order: `libraries/http-response` and `libraries/security`. Then run `mvn spring-boot:run` in this directory. The endpoint requires `Authorization: Bearer <token>`:

* `POST /companies`: creates a company and takes the owner from the token's `sub`.

A successful creation answers with HTTP 201 and the format `{"success":true,"message":"Empresa creada","data":{...}}`.

Example body to create one:

```json
{
  "name": "Mi empresa",
  "legalName": "Mi empresa SRL",
  "taxId": "401007551",
  "companyType": "PERSONA_JURIDICA",
  "economicActivity": "SERVICIOS",
  "email": "contacto@ejemplo.com",
  "country": "DO",
  "province": "Santo Domingo",
  "municipality": "Santo Domingo Este",
  "currency": "DOP",
  "address": "Calle principal 1"
}
```

The `legalName` and `address` fields are optional. If `legalName` is not sent or is empty, `name` is used; if `address` is omitted, it is stored as empty text. `economicActivity` and `municipality` are still required.

The RNC (9 digits) or the cédula (11) is accepted with or without hyphens, validated with its check digit and stored as digits only. `PERSONA_JURIDICA` requires an RNC; `PERSONA_FISICA` accepts a cédula or an RNC. The email must have a valid format and a domain with a dot. The currency must be an ISO 4217 code of three uppercase letters recognized by Java, for example `DOP` or `USD`. Province and municipality are text: a related geographic catalog would be preferable to enums if it becomes necessary to validate that a municipality belongs to a province.

## Database

Flyway applies `src/main/resources/db/migration/V<n>__<name>.sql` at startup and Hibernate only checks that the
entities match (`ddl-auto: validate`): if they do not, the service does not start. To change a table, add the next
migration in the same change as the entity. A merged migration is never edited: a mistake is fixed with another one.
A database from before Flyway is marked as version 1, which is the schema it already had.

## gRPC

The shared contract is in `libraries/company-contract/src/main/proto/company.proto`. The server starts on `COMPANY_GRPC_PORT` (`50051` by default) and validates the JWT sent in the `authorization` metadata; the owner comes exclusively from the `sub`. The gRPC port is only available on Compose's internal network. Locally, also install `libraries/validation`, `libraries/grpc-communication` and `libraries/company-contract` with `mvn install` before compiling this service. The service exposes no HTTP endpoint for companies; the frontend must use `http://localhost:8082/companies` through the gateway.

The current configuration uses gRPC without TLS for development. Before using an untrusted network, configure TLS credentials at both ends to protect the tokens.
