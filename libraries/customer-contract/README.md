# Contrato gRPC de clientes

`src/main/proto/customer.proto` define el servicio `sanigest.customer.v1.CustomerService` que implementa
customer-service y consume el gateway. Maven genera las clases Java y los stubs durante `generate-sources`; no se
editan a mano.

Después de cambiar el `.proto`:

```sh
mvn -pl libraries/customer-contract install -DskipTests
```

Los mensajes con datos personales están marcados como `SENSIBLE`: no se registran ni se usa su `toString()`.
