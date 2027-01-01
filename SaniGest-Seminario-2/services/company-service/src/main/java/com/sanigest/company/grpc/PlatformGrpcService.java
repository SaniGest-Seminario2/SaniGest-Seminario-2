package com.sanigest.company.grpc;

import com.sanigest.company.client.CurrentUserResolver;
import com.sanigest.company.dtos.integration.CurrentUserIdentity;
import com.sanigest.company.dtos.query.PageQuery;
import com.sanigest.company.mappers.PlatformGrpcMapper;
import com.sanigest.company.service.PlatformAdministrationService;
import com.sanigest.contract.company.v1.*;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.errors.grpc.GrpcUnaryHandler;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * gRPC entry of the platform panel. Every operation goes through {@link #unary}, which requires
 * {@code com.sanigest.security.jwt.PlatformAccess} before anything else: company permissions are not valid here. Neither
 * the search nor the reason is written to the log.
 */
@Component
public class PlatformGrpcService extends PlatformServiceGrpc.PlatformServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(PlatformGrpcService.class);

    private final PlatformAdministrationService administration;
    private final CurrentUserResolver currentUser;

    public PlatformGrpcService(PlatformAdministrationService administration, CurrentUserResolver currentUser) {
        this.administration = administration;
        this.currentUser = currentUser;
    }

    @Override
    public void getPlatformSummary(GetPlatformSummaryRequest request, StreamObserver<PlatformSummaryResponse> observer) {
        unary("GetPlatformSummary", observer, actor -> PlatformGrpcMapper.toResponse(administration.getSummary(actor)));
    }

    @Override
    public void listPlatformCompanies(ListPlatformCompaniesRequest request,
            StreamObserver<ListPlatformCompaniesResponse> observer) {
        unary("ListPlatformCompanies", observer,
            actor -> PlatformGrpcMapper.toCompanies(administration.listCompanies(actor,
                PlatformGrpcMapper.filter(request))));
    }

    @Override
    public void openPlatformCompany(OpenPlatformCompanyRequest request,
            StreamObserver<PlatformCompanyDetailResponse> observer) {
        unary("OpenPlatformCompany", observer, actor -> PlatformGrpcMapper.toResponse(
            administration.open(actor, companyId(request.getCompanyId()), request.getReason())));
    }

    @Override
    public void setComplimentaryPlan(SetComplimentaryPlanRequest request,
            StreamObserver<PlatformCompanyDetailResponse> observer) {
        unary("SetComplimentaryPlan", observer,
            actor -> PlatformGrpcMapper.toResponse(administration.setComplimentary(actor,
            companyId(request.getCompanyId()), request.getComplimentary(), request.getReason())));
    }

    @Override
    public void extendTrial(ExtendTrialRequest request, StreamObserver<PlatformCompanyDetailResponse> observer) {
        unary("ExtendTrial", observer, actor -> PlatformGrpcMapper.toResponse(administration.extendTrial(actor,
            companyId(request.getCompanyId()), PlatformGrpcMapper.endsOn(request.getEndsOn()), request.getReason())));
    }

    @Override
    public void setCompanySuspension(SetCompanySuspensionRequest request,
            StreamObserver<PlatformCompanyDetailResponse> observer) {
        unary("SetCompanySuspension", observer,
            actor -> PlatformGrpcMapper.toResponse(administration.setSuspended(actor,
            companyId(request.getCompanyId()), request.getSuspended(), request.getReason())));
    }

    @Override
    public void listPlatformPayments(ListPlatformPaymentsRequest request,
            StreamObserver<ListPlatformPaymentsResponse> observer) {
        unary("ListPlatformPayments", observer,
            actor -> PlatformGrpcMapper.toPayments(administration.listPayments(actor,
            PageQuery.of(request.getPage(), request.getSize()),
            PlatformGrpcMapper.parseApproved(request.getResult()))));
    }

    @Override
    public void listPlatformAccesses(ListPlatformAccessesRequest request,
            StreamObserver<ListPlatformAccessesResponse> observer) {
        unary("ListPlatformAccesses", observer, actor -> PlatformGrpcMapper.toAccesses(
            administration.listAccesses(actor, PageQuery.of(request.getPage(), request.getSize()))));
    }

    private static long companyId(long id) {
        if (id <= 0) {
            throw CommonErrors.invalidCompanyId();
        }
        return id;
    }

    private <T> void unary(String operation, StreamObserver<T> observer, Function<CurrentUserIdentity, T> call) {
        GrpcUnaryHandler.unary(log, operation, observer, () -> {
            com.sanigest.security.jwt.PlatformAccess.findDenialReason(GrpcSecurityContext.getJwt())
                .ifPresent(reason -> {
                throw new ServiceException(ErrorCode.PERMISSION_DENIED, reason);
            });
            // Resolves the account (active and with a verified email) before opening the transaction.
            return call.apply(currentUser.resolve());
        });
    }
}
