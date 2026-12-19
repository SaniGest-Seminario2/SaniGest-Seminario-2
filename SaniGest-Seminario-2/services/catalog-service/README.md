# Catalog Service

Catálogo: productos y servicios por empresa. HTTP 8088 (solo actuator), gRPC 50055
(`sanigest.catalog.v1.ProductService`). Se usa a través del gateway: `GET` y `POST /companies/{companyId}/products`,
`GET /companies/{companyId}/products/summary`, `GET` y `PUT /companies/{companyId}/products/{productId}`.
Detalle en [docs/product-api.md](../../docs/product-api.md).

```bash
mvn -pl services/catalog-service -am test   # Testcontainers: requiere Docker
```

Paquetes: `client` (User/Company/Purchasing Service), `policy` (reglas entre campos y cálculos de precio), `service`
(fachada fuera de transacción + servicio `@Transactional`), `grpc`, `mappers`, `metrics`, `entity`, `repository`,
`enums`, `dtos`, `config`, `utils`. No hay `messaging`: todavía no publica eventos.
