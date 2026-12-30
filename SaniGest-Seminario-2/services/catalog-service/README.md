# Catalog Service

Catalog: products and services per company. HTTP 8088 (actuator only), gRPC 50055
(`sanigest.catalog.v1.ProductService`). It is used through the gateway: `GET` and `POST /companies/{companyId}/products`,
`GET /companies/{companyId}/products/summary`, `GET` and `PUT /companies/{companyId}/products/{productId}`.
Details in [docs/product-api.md](../../docs/product-api.md).

```bash
mvn -pl services/catalog-service -am test   # Testcontainers: requires Docker
```

Packages: `client` (User/Company/Purchasing Service), `policy` (cross-field rules and price calculations), `service`
(facade outside the transaction + `@Transactional` service), `grpc`, `mappers`, `metrics`, `entity`, `repository`,
`enums`, `dtos`, `config`, `utils`. There is no `messaging`: it does not publish events yet.
