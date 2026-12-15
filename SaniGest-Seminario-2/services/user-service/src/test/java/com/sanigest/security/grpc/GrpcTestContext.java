package com.sanigest.security.grpc;

import io.grpc.Context;

import org.springframework.security.oauth2.jwt.Jwt;

public final class GrpcTestContext {

    private GrpcTestContext() {}

    public static void runWithJwt(
        Jwt jwt,
        Runnable operation
    ) {
        Context context = Context.current()
            .withValue(GrpcSecurityContext.JWT, jwt);

        context.run(operation);
    }

    public static void runWithoutJwt(
        Runnable operation
    ) {
        Context context = Context.current()
            .withValue(GrpcSecurityContext.JWT, null);

        context.run(operation);
    }
}
