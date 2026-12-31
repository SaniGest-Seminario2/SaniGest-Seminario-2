# Shared error handling

The `com.sanigest:errors` library defines common categories (`ErrorCode`), `ServiceException` and conversions for gRPC and HTTP. Add the dependency to the service and throw a classified exception when the message is safe for the client:

```java
throw new ServiceException(ErrorCode.NOT_FOUND, "Company not found");
```

At the gRPC boundary use `ErrorMapper.toGrpc(error)`. In the gateway, `ErrorMapper.toHttp(status)` provides the HTTP code, message and details for `ApiResponse.error`. Unexpected errors and internal errors do not expose their details. Log unexpected exceptions in the service that catches them. The library does not install global handlers automatically; each entry point must use the appropriate converter.

`RemoteErrors.translate(status, dependency)` converts the failure of a gRPC dependency without exposing it: any unexpected status is an internal error.
