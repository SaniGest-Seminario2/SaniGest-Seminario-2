# gRPC communication

This library contains utilities for gRPC channels, servers and errors, as well as reusable clients such as `com.sanigest.grpc.company.CompanyServiceClient`. The company contract and messages are in `libraries/company-contract`, which generates the Java stubs from `company.proto`.

The client receives a `GrpcClient` and a deadline; `createCompany` accepts the generated message, the authorization header and a `StreamObserver`. The service that uses it manages the channel and its closing. The implementation that receives the call and applies the business logic stays in company-service.

From the root, Maven resolves the modules in order with `mvn -pl services/gateway-service -am test`. To install libraries separately, first install `libraries/company-contract` and then `libraries/grpc-communication`. Java 21 is required.

The current connections use plaintext for development. For untrusted networks, configure TLS at both ends.
