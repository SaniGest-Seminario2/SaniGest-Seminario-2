# Contrato gRPC de facturación

`src/main/proto/invoice.proto` define el servicio `sanigest.billing.v1.InvoiceService` que implementa billing-service
y consume el gateway. Maven genera las clases Java y los stubs durante `generate-sources`; no se editan a mano.

Después de cambiar el `.proto`:

```sh
mvn -f libraries/billing-contract/pom.xml install -DskipTests
```

Las facturas llevan datos fiscales (NCF, RNC/cédula del cliente, importes): no se registran ni se usa su `toString()`.
