# Catalog gRPC contract

`src/main/proto/product.proto` defines the `sanigest.catalog.v1.ProductService` service, implemented by catalog-service
and consumed by the gateway. Maven generates the Java classes and the stubs during `generate-sources`; they are not
edited by hand.

After changing the `.proto`:

```sh
mvn -pl libraries/catalog-contract install -DskipTests
```
