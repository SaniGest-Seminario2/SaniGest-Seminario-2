# Catalog Service

Catalog: products and services per company, and their stock. HTTP 8088 (actuator only), gRPC 50055
(`sanigest.catalog.v1.ProductService` and `InventoryService`). It is used through the gateway: `GET` and `POST
/companies/{companyId}/products`, `GET /companies/{companyId}/products/summary`, `GET` and `PUT
/companies/{companyId}/products/{productId}`. Details in [docs/product-api.md](../../docs/product-api.md).

```bash
mvn -pl services/catalog-service -am test   # Testcontainers: requires Docker
```

Packages: `client` (User/Company/Purchasing Service), `policy` (cross-field rules and price calculations), `service`
(facade outside the transaction + `@Transactional` service), `grpc`, `mappers`, `metrics`, `entity`, `repository`,
`enums`, `dtos`, `config`, `utils`, `messaging` (product costs for analytics).

`inventory` is a context of its own, with the same packages inside: movements, reservations, adjustments and the consumer
of `inventory.stock-movements.v1`. The rest of the service only uses the interface `Inventory`; `ArchitectureTest` fails
otherwise. The stock operations of `ProductService` only forward to `InventoryService` until their callers move.

Stock is kept by warehouse (`stock_levels`) and `products.current_stock` is the sum. Only `StockLevels` changes units. Every
company has one default warehouse, `ALM-01`, created with its first product; for now everything enters and leaves there.

## Database

Flyway applies `src/main/resources/db/migration/V<n>__<name>.sql` at startup and Hibernate only checks that the
entities match (`ddl-auto: validate`): if they do not, the service does not start. To change a table, add the next
migration in the same change as the entity. A merged migration is never edited: a mistake is fixed with another one.
A database from before Flyway is marked as version 1, which is the schema it already had.
