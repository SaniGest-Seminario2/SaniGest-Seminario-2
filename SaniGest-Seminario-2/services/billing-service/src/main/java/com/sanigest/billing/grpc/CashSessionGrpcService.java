package com.sanigest.billing.grpc;

import com.sanigest.billing.mappers.CashGrpcMapper;
import com.sanigest.billing.metrics.BillingOperationMetrics;
import com.sanigest.billing.utils.facade.CashSessionFacade;
import com.sanigest.contract.billing.v1.CashSessionDetailResponse;
import com.sanigest.contract.billing.v1.CashSessionResponse;
import com.sanigest.contract.billing.v1.CashSessionServiceGrpc;
import com.sanigest.contract.billing.v1.CloseSessionRequest;
import com.sanigest.contract.billing.v1.ExtendSessionRequest;
import com.sanigest.contract.billing.v1.GetCurrentSessionRequest;
import com.sanigest.contract.billing.v1.GetSessionRequest;
import com.sanigest.contract.billing.v1.ListSessionsRequest;
import com.sanigest.contract.billing.v1.ListSessionsResponse;
import com.sanigest.contract.billing.v1.OpenSessionRequest;
import com.sanigest.contract.billing.v1.RegisterCollectionRequest;
import com.sanigest.contract.billing.v1.RegisterCollectionResponse;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.grpc.GrpcUnaryHandler;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * gRPC entry layer of the cash register. The interceptors already validated the JWT and the calling service; here
 * that JWT is forwarded to User and Company Service. Amounts, references and notes are never logged: only IDs,
 * codes and duration.
 */
@Component
public class CashSessionGrpcService extends CashSessionServiceGrpc.CashSessionServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(CashSessionGrpcService.class);
    private static final String CURRENT = "GetCurrentSession";
    private static final String OPEN = "OpenSession";
    private static final String EXTEND = "ExtendSession";
    private static final String CLOSE = "CloseSession";
    private static final String GET = "GetSession";
    private static final String LIST = "ListSessions";
    private static final String COLLECT = "RegisterCollection";

    private final CashGrpcMapper mapper;
    private final CashSessionFacade cash;
    private final BillingOperationMetrics metrics;

    public CashSessionGrpcService(CashGrpcMapper mapper, CashSessionFacade cash, BillingOperationMetrics metrics) {
        this.mapper = mapper;
        this.cash = cash;
        this.metrics = metrics;
    }

    @Override
    public void getCurrentSession(GetCurrentSessionRequest request, StreamObserver<CashSessionResponse> observer) {
        GrpcUnaryHandler.unary(log, CURRENT, observer, () -> {
            if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
            return mapper.toResponse(cash.getCurrentSession(request.getCompanyId(), currentAuthorization()));
        }, metricsListener(CURRENT));
    }

    @Override
    public void openSession(OpenSessionRequest request, StreamObserver<CashSessionResponse> observer) {
        GrpcUnaryHandler.unary(log, OPEN, observer, () -> {
            var command = mapper.toCommand(request);
            var session = cash.open(command, currentAuthorization());
            log.info("{}: companyId={}, sessionId={}", OPEN, command.companyId(), session.getId());
            return mapper.toResponse(session);
        }, metricsListener(OPEN));
    }

    @Override
    public void extendSession(ExtendSessionRequest request, StreamObserver<CashSessionResponse> observer) {
        GrpcUnaryHandler.unary(log, EXTEND, observer, () -> {
            var command = mapper.toCommand(request);
            var session = cash.extend(command, currentAuthorization());
            log.info("{}: companyId={}, sessionId={}", EXTEND, command.companyId(), session.getId());
            return mapper.toResponse(session);
        }, metricsListener(EXTEND));
    }

    @Override
    public void closeSession(CloseSessionRequest request, StreamObserver<CashSessionResponse> observer) {
        GrpcUnaryHandler.unary(log, CLOSE, observer, () -> {
            var command = mapper.toCommand(request);
            var session = cash.close(command, currentAuthorization());
            log.info("{}: companyId={}, sessionId={}", CLOSE, command.companyId(), session.getId());
            return mapper.toResponse(session);
        }, metricsListener(CLOSE));
    }

    @Override
    public void getSession(GetSessionRequest request, StreamObserver<CashSessionDetailResponse> observer) {
        GrpcUnaryHandler.unary(log, GET, observer, () -> {
            if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
            return mapper.toResponse(cash.get(request.getCompanyId(), mapper.toSessionId(request.getSessionId()),
                currentAuthorization()));
        }, metricsListener(GET));
    }

    @Override
    public void listSessions(ListSessionsRequest request, StreamObserver<ListSessionsResponse> observer) {
        GrpcUnaryHandler.unary(log, LIST, observer,
            () -> mapper.toListResponse(cash.list(mapper.toQuery(request), currentAuthorization(), mapper::toSession)),
            metricsListener(LIST));
    }

    /** The response is emitted after the commit (or it is the collection already recorded with the same key). */
    @Override
    public void registerCollection(RegisterCollectionRequest request, StreamObserver<RegisterCollectionResponse> observer) {
        GrpcUnaryHandler.unary(log, COLLECT, observer, () -> {
            var command = mapper.toCommand(request);
            var result = cash.collect(command, currentAuthorization());
            log.info("{}: companyId={}, sessionId={}, collectionId={}", COLLECT, command.companyId(),
                command.sessionId(), result.collection().getId());
            return mapper.toResponse(result);
        }, metricsListener(COLLECT));
    }

    private static String currentAuthorization() {
        return "Bearer " + GrpcSecurityContext.getJwt().getTokenValue();
    }

    private <T> GrpcUnaryHandler.Listener<T> metricsListener(String operation) {
        return new GrpcUnaryHandler.Listener<>() {
            @Override
            public void recordSuccess(T response, Duration elapsed) {
                metrics.recordSuccess(operation, elapsed);
            }

            @Override
            public void recordFailure(ErrorCode code, Duration elapsed) {
                metrics.recordFailure(operation, code, elapsed);
            }
        };
    }
}
