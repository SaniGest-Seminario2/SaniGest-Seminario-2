# Billing Service

Billing: sales invoices per company (drafts, and issuing with NCF `B01`/`B02`). HTTP 8089 (actuator only), gRPC
50056 (`sanigest.billing.v1.InvoiceService`). It is used through the gateway:

- `POST` and `GET /companies/{companyId}/invoices`, `GET` and `PUT /companies/{companyId}/invoices/{invoiceId}`
  ([docs/invoice-api.md](../../docs/invoice-api.md)). It calls customer-service (`GetCustomer`) for the customer and
  catalog-service (`GetProduct`) for the lines, with the user's JWT.
- `GET` and `POST /companies/{companyId}/movements`, `GET /companies/{companyId}/movements/{movementId}`: income and expenses,
  with voiding (`/void`), a supporting document (`/support`) and CSV (`/movements/export`)
  ([docs/movement-api.md](../../docs/movement-api.md)). Supplier payments arrive from purchasing-service over Kafka.

```bash
mvn -pl services/billing-service -am test   # Testcontainers: requires Docker
```

Packages: `client` (User/Company/Customer/Catalog Service), `policy` (invoice rules and amount calculation),
`service` (facade outside the transaction + `@Transactional` service), `grpc`, `mappers`, `metrics`, `entity`,
`repository` (includes the `FAC-` running number and the NCF sequence), `enums`, `dtos`, `config`, `utils`,
`messaging` (events through the outbox and the supplier payments consumer).

## Database

Flyway applies `src/main/resources/db/migration/V<n>__<name>.sql` at startup and Hibernate only checks that the
entities match (`ddl-auto: validate`): if they do not, the service does not start. To change a table, add the next
migration in the same change as the entity. A merged migration is never edited: a mistake is fixed with another one.
A database from before Flyway is marked as version 1, which is the schema it already had.
