# Purchasing gRPC contract

`src/main/proto/supplier.proto` defines the `sanigest.purchasing.v1.SupplierService` service, implemented by
purchasing-service and consumed by the gateway. Maven generates the Java classes and the stubs during
`generate-sources`; they are not edited by hand.

After changing the `.proto`:

```sh
mvn -pl libraries/purchasing-contract install -DskipTests
```

The messages with contact data are marked as `SENSITIVE`: they are not logged and their `toString()` is not used.
