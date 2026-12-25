# Purchasing Service

Compras: proveedores y compras, gastos y activos por empresa. HTTP 8087 (solo actuator), gRPC 50054
(`sanigest.purchasing.v1.SupplierService` y `PurchaseService`). Se usa a través del gateway:

- `POST` y `GET /companies/{companyId}/suppliers`, `GET` y `PUT /companies/{companyId}/suppliers/{supplierId}`
  ([docs/supplier-api.md](../../docs/supplier-api.md)).
- `POST` y `GET /companies/{companyId}/purchases`, `GET` y `PUT /companies/{companyId}/purchases/{purchaseId}`
  ([docs/purchase-api.md](../../docs/purchase-api.md)). Llama a catalog-service (`GetProduct`) para las líneas de
  compra.

```bash
mvn -pl services/purchasing-service -am test   # Testcontainers: requiere Docker
```

Paquetes: `client` (User/Company/Catalog Service), `policy` (reglas de proveedores y compras, cálculo de importes), `service` (fachada fuera de
transacción + servicio `@Transactional`), `grpc`, `mappers`, `metrics`, `entity`, `repository`, `enums`, `dtos`,
`config`, `utils`, `messaging` (outbox: existencias, compras registradas y pagos a proveedores para ingresos y egresos,
[docs/movement-api.md](../../docs/movement-api.md)).
