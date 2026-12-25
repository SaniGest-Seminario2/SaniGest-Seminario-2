# Billing Service

Facturación: facturas de venta por empresa (borrador y emisión con NCF `B01`/`B02`). HTTP 8089 (solo actuator), gRPC
50056 (`sanigest.billing.v1.InvoiceService`). Se usa a través del gateway:

- `POST` y `GET /companies/{companyId}/invoices`, `GET` y `PUT /companies/{companyId}/invoices/{invoiceId}`
  ([docs/invoice-api.md](../../docs/invoice-api.md)). Llama a customer-service (`GetCustomer`) para el cliente y a
  catalog-service (`GetProduct`) para las líneas, con el JWT del usuario.
- `GET` y `POST /companies/{companyId}/movements`, `GET /companies/{companyId}/movements/{movementId}`: ingresos y egresos,
  con anulación (`/void`), soporte (`/support`) y CSV (`/movements/export`)
  ([docs/movement-api.md](../../docs/movement-api.md)). Los pagos a proveedores llegan de purchasing-service por Kafka.

```bash
mvn -pl services/billing-service -am test   # Testcontainers: requiere Docker
```

Paquetes: `client` (User/Company/Customer/Catalog Service), `policy` (reglas de la factura y cálculo de importes),
`service` (fachada fuera de transacción + servicio `@Transactional`), `grpc`, `mappers`, `metrics`, `entity`,
`repository` (incluye el correlativo `FAC-` y la secuencia de NCF), `enums`, `dtos`, `config`, `utils`,
`messaging` (eventos por el outbox y consumidor de pagos a proveedores).
