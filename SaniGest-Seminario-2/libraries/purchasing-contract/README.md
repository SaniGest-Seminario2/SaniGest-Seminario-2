# Contrato gRPC de compras

`src/main/proto/supplier.proto` define el servicio `sanigest.purchasing.v1.SupplierService` que implementa
purchasing-service y consume el gateway. Maven genera las clases Java y los stubs durante `generate-sources`; no se
editan a mano.

Después de cambiar el `.proto`:

```sh
mvn -pl libraries/purchasing-contract install -DskipTests
```

Los mensajes con datos de contacto están marcados como `SENSIBLE`: no se registran ni se usa su `toString()`.
