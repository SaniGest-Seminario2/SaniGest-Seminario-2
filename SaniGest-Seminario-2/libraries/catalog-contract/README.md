# Contrato gRPC del catálogo

`src/main/proto/product.proto` define el servicio `sanigest.catalog.v1.ProductService` que implementa
catalog-service y consume el gateway. Maven genera las clases Java y los stubs durante `generate-sources`; no se
editan a mano.

Después de cambiar el `.proto`:

```sh
mvn -pl libraries/catalog-contract install -DskipTests
```
