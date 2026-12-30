# Purchasing Service

Purchasing: suppliers, and purchases, expenses and assets per company. HTTP 8087 (actuator only), gRPC 50054
(`sanigest.purchasing.v1.SupplierService` and `PurchaseService`). It is used through the gateway:

- `POST` and `GET /companies/{companyId}/suppliers`, `GET` and `PUT /companies/{companyId}/suppliers/{supplierId}`
  ([docs/supplier-api.md](../../docs/supplier-api.md)).
- `POST` and `GET /companies/{companyId}/purchases`, `GET` and `PUT /companies/{companyId}/purchases/{purchaseId}`
  ([docs/purchase-api.md](../../docs/purchase-api.md)). It calls catalog-service (`GetProduct`) for the purchase
  lines.

```bash
mvn -pl services/purchasing-service -am test   # Testcontainers: requires Docker
```

Packages: `client` (User/Company/Catalog Service), `policy` (supplier and purchase rules, amount calculation), `service` (facade outside the
transaction + `@Transactional` service), `grpc`, `mappers`, `metrics`, `entity`, `repository`, `enums`, `dtos`,
`config`, `utils`, `messaging` (outbox: stock, recorded purchases and supplier payments for income and expenses,
[docs/movement-api.md](../../docs/movement-api.md)).

## Database

Flyway applies `src/main/resources/db/migration/V<n>__<name>.sql` at startup and Hibernate only checks that the
entities match (`ddl-auto: validate`): if they do not, the service does not start. To change a table, add the next
migration in the same change as the entity. A merged migration is never edited: a mistake is fixed with another one.
A database from before Flyway is marked as version 1, which is the schema it already had.
