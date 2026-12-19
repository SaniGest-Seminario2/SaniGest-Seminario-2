# Purchasing Service

Compras: por ahora, proveedores por empresa. HTTP 8087 (solo actuator), gRPC 50054
(`sanigest.purchasing.v1.SupplierService`). Se usa a través del gateway: `POST` y `GET
/companies/{companyId}/suppliers`, `GET` y `PUT /companies/{companyId}/suppliers/{supplierId}`.
Detalle en [docs/supplier-api.md](../../docs/supplier-api.md).

```bash
mvn -pl services/purchasing-service -am test   # Testcontainers: requiere Docker
```

Paquetes: `client` (User/Company Service), `policy` (documento y plazo de crédito), `service` (fachada fuera de
transacción + servicio `@Transactional`), `grpc`, `mappers`, `metrics`, `entity`, `repository`, `enums`, `dtos`,
`config`, `utils`. No hay `messaging`: todavía no publica eventos.
