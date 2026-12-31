package com.sanigest.billing.grpc;

import com.sanigest.billing.client.CurrentUserResolver;
import com.sanigest.billing.repository.InvoiceQuota;
import com.sanigest.contract.billing.v1.CountIssuedInvoicesRequest;
import com.sanigest.contract.billing.v1.CountIssuedInvoicesResponse;
import com.sanigest.contract.billing.v1.PlatformUsageServiceGrpc;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.GrpcUnaryHandler;
import com.sanigest.errors.ServiceException;
import com.sanigest.security.grpc.GrpcSecurityContext;
import com.sanigest.security.jwt.PlatformAccess;

import io.grpc.stub.StreamObserver;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Invoice usage for the platform panel. It does not check company permissions: it requires {@link PlatformAccess} and
 * an active account. company-service, which serves each screen of the panel, records the access.
 */
@Component
public class PlatformUsageGrpcService extends PlatformUsageServiceGrpc.PlatformUsageServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(PlatformUsageGrpcService.class);
    private static final int MAX_COMPANIES = 100;

    private final InvoiceQuota quota;
    private final CurrentUserResolver currentUser;

    public PlatformUsageGrpcService(InvoiceQuota quota, CurrentUserResolver currentUser) {
        this.quota = quota;
        this.currentUser = currentUser;
    }

    @Override
    public void countIssuedInvoices(CountIssuedInvoicesRequest request,
            StreamObserver<CountIssuedInvoicesResponse> observer) {
        GrpcUnaryHandler.unary(log, "CountIssuedInvoices", observer, () -> {
            var jwt = GrpcSecurityContext.getJwt();
            PlatformAccess.denial(jwt).ifPresent(reason -> {
                throw new ServiceException(ErrorCode.PERMISSION_DENIED, reason);
            });
            currentUser.resolve("Bearer " + jwt.getTokenValue());
            var ids = request.getCompanyIdsList();
            if (ids.isEmpty() || ids.size() > MAX_COMPANIES) {
                throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "companyIds: countBetween(min=1|max=" + MAX_COMPANIES + ")");
            }
            return CountIssuedInvoicesResponse.newBuilder().putAllIssued(quota.issuedThisMonth(ids)).build();
        });
    }
}
