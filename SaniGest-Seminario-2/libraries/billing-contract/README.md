# Billing gRPC contract

`src/main/proto/invoice.proto` defines `sanigest.billing.v1.InvoiceService` and `src/main/proto/receivable.proto`,
`sanigest.billing.v1.ReceivableService` (accounts receivable and payments). Both are implemented by billing-service
and consumed by the gateway. Maven generates the Java classes and the stubs during `generate-sources`; they are not edited by hand.

After changing the `.proto`:

```sh
mvn -f libraries/billing-contract/pom.xml install -DskipTests
```

Invoices carry tax data (NCF, the customer's RNC/cédula, amounts): they are not logged and their `toString()` is not used.
