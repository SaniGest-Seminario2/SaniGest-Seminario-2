# Customer gRPC contract

`src/main/proto/customer.proto` defines the `sanigest.customer.v1.CustomerService` service, implemented by
customer-service and consumed by the gateway. Maven generates the Java classes and the stubs during `generate-sources`;
they are not edited by hand.

After changing the `.proto`:

```sh
mvn -pl libraries/customer-contract install -DskipTests
```

The messages with personal data are marked as `SENSITIVE`: they are not logged and their `toString()` is not used.
