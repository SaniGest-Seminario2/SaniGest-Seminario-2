# Customer Service

Customers per company. HTTP 8086 (actuator only), gRPC 50053 (`sanigest.customer.v1.CustomerService`). It is used
through the gateway: `POST /companies/{companyId}/customers`. Details in [docs/customer-api.md](../../docs/customer-api.md).

```bash
mvn -pl services/customer-service -am test   # Testcontainers: requires Docker
```

Packages: `client` (User/Company Service), `policy` (document and receipt rules), `service` (facade outside the
transaction + `@Transactional` service), `grpc`, `mappers`, `metrics`, `entity`, `repository`, `enums`, `dtos`,
`config`, `utils`. There is no `messaging`: it does not publish events yet.
