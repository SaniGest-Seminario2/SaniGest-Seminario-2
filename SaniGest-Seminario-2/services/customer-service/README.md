# Customer Service

Customers per company. HTTP 8086 (actuator only), gRPC 50053 (`sanigest.customer.v1.CustomerService`). It is used
through the gateway: `POST /companies/{companyId}/customers`. Contract: [customer.proto](../../libraries/customer-contract/src/main/proto/customer.proto).

```bash
mvn -pl services/customer-service -am test   # Testcontainers: requires Docker
```

Packages: `client` (User/Company Service), `policy` (document and receipt rules), `service` (facade outside the
transaction + `@Transactional` service), `grpc`, `mappers`, `metrics`, `entity`, `repository`, `enums`, `dtos`,
`config`, `utils`. There is no `messaging`: it does not publish events yet.

## Database

Flyway applies `src/main/resources/db/migration/V<n>__<name>.sql` at startup and Hibernate only checks that the
entities match (`ddl-auto: validate`): if they do not, the service does not start. To change a table, add the next
migration in the same change as the entity. A merged migration is never edited: a mistake is fixed with another one.
A database from before Flyway is marked as version 1, which is the schema it already had.
