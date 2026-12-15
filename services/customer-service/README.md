# Customer Service

Clientes por empresa. HTTP 8086 (solo actuator), gRPC 50053 (`sanigest.customer.v1.CustomerService`). Se usa a
través del gateway: `POST /companies/{companyId}/customers`. Detalle en [docs/customer-api.md](../../docs/customer-api.md).

```bash
mvn -pl services/customer-service -am test   # Testcontainers: requiere Docker
```

Paquetes: `client` (User/Company Service), `policy` (reglas de documento y comprobante), `service` (fachada fuera de
transacción + servicio `@Transactional`), `grpc`, `mappers`, `metrics`, `entity`, `repository`, `enums`, `dtos`,
`config`, `utils`. No hay `messaging`: todavía no publica eventos.
