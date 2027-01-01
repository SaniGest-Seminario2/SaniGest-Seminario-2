# Catalog Service

Catalog: products and services per company, and their stock. HTTP 8088 (actuator only), gRPC 50055
(`sanigest.catalog.v1.ProductService` and `InventoryService`). It is used through the gateway: `GET` and `POST
/companies/{companyId}/products`, `GET /companies/{companyId}/products/summary`, `GET` and `PUT
/companies/{companyId}/products/{productId}`. Contract: [product.proto](../../libraries/catalog-contract/src/main/proto/product.proto).

```bash
mvn -pl services/catalog-service -am test   # Testcontainers: requires Docker
```

Packages: `client` (User/Company/Purchasing Service), `policy` (cross-field rules and price calculations), `service`
(facade outside the transaction + `@Transactional` service), `grpc`, `mappers`, `metrics`, `entity`, `repository`,
`enums`, `dtos`, `config`, `utils`, `messaging` (product costs for analytics).

`inventory` is a context of its own, with the same packages inside: movements, reservations, adjustments and the consumer
of `inventory.stock-movements.v1`. The rest of the service only uses the interface `Inventory`; `ArchitectureTest` fails
otherwise.

Stock is kept by warehouse (`stock_levels`) and `products.current_stock` is their sum plus what is in transit between them (`in_transit`). Only `StockLevelRepository` changes units. Every
company has one default warehouse, created as `ALM-01` with its first product: it is that of whatever does not say which one.
Stock does not go below zero: a sale that exceeds it is rejected when reserving. If the company sets
`inventory.allowNegativeStock` (Company Service), nothing is rejected and the movement, which carries that setting in
`allowNegative`, leaves the stock negative until something comes in.

The stock is valued at the moving average cost, per company and product (`products.inventory_value` and `average_cost`), with the
rule in `InventoryValue`. Units only move through `StockLedger`, which writes the units, the value and the history together:
the movements of a product add up to its stock and its value. Editing the cost of the record does not change the value: a revaluation does (`StockRevaluationService`).

Each document that changes the value publishes one `inventory.stock.valued` on `inventory.valued-movements.v1`, for the accounting.
The Kardex reads the history by business date, so it adds up its own balances: the stored ones are in order of arrival.

A transfer (`StockTransferService`) goes `DRAFT` → `IN_TRANSIT` → `RECEIVED`, or `CANCELLED` before sending. What is in transit is in
no warehouse and cannot be sold, but it still counts in the company's units and value: its movements are worth 0.00 and are not
published. What is missing when it is closed goes back to the source and leaves with an adjustment for `LOSS`, at the average cost.

A movement event with a warehouse of another company is rejected (`rejected_stock_messages`).

## Database

Flyway applies `src/main/resources/db/migration/V<n>__<name>.sql` at startup and Hibernate only checks that the
entities match (`ddl-auto: validate`): if they do not, the service does not start. To change a table, add the next
migration in the same change as the entity. A merged migration is never edited: a mistake is fixed with another one.
A database from before Flyway is marked as version 1, which is the schema it already had.
