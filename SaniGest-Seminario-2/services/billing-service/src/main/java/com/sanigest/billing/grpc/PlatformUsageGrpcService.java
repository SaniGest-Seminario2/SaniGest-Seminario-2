package com.sanigest.billing.grpc;

import com.sanigest.billing.utils.facade.PlatformUsageFacade;
import com.sanigest.contract.billing.v1.CountIssuedInvoicesRequest;
import com.sanigest.contract.billing.v1.CountIssuedInvoicesResponse;
import com.sanigest.contract.billing.v1.PlatformUsageServiceGrpc;
import com.sanigest.errors.grpc.GrpcUnaryHandler;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Invoice usage for the platform panel: {@link PlatformUsageFacade} decides who can see it. */
@Component
public class PlatformUsageGrpcService extends PlatformUsageServiceGrpc.PlatformUsageServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(PlatformUsageGrpcService.class);

    private final PlatformUsageFacade usage;

    public PlatformUsageGrpcService(PlatformUsageFacade usage) {
        this.usage = usage;
    }

    @Override
    public void countIssuedInvoices(CountIssuedInvoicesRequest request,
            StreamObserver<CountIssuedInvoicesResponse> observer) {
        GrpcUnaryHandler.unary(log, "CountIssuedInvoices", observer, () -> CountIssuedInvoicesResponse.newBuilder()
            .putAllIssued(usage.issuedThisMonth(GrpcSecurityContext.getJwt(), request.getCompanyIdsList())).build());
    }
}
