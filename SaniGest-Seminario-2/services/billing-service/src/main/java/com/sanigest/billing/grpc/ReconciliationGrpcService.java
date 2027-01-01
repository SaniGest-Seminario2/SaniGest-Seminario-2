package com.sanigest.billing.grpc;

import com.sanigest.billing.dtos.view.Reconciliation;
import com.sanigest.billing.mappers.ReconciliationGrpcMapper;
import com.sanigest.billing.metrics.BillingOperationMetrics;
import com.sanigest.billing.utils.facade.ReconciliationFacade;
import com.sanigest.contract.billing.v1.GetReconciliationRequest;
import com.sanigest.contract.billing.v1.ImportStatementRequest;
import com.sanigest.contract.billing.v1.ImportStatementResponse;
import com.sanigest.contract.billing.v1.ListUnreconciledMovementsRequest;
import com.sanigest.contract.billing.v1.ListUnreconciledMovementsResponse;
import com.sanigest.contract.billing.v1.ReconcileLineRequest;
import com.sanigest.contract.billing.v1.ReconciliationCount;
import com.sanigest.contract.billing.v1.ReconciliationPeriodRequest;
import com.sanigest.contract.billing.v1.ReconciliationResponse;
import com.sanigest.contract.billing.v1.ReconciliationServiceGrpc;
import com.sanigest.contract.billing.v1.StatementLine;
import com.sanigest.contract.billing.v1.UndoReconciliationRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.grpc.GrpcUnaryHandler;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** gRPC adapter of the bank reconciliation. It does not log descriptions, references or amounts. */
@Component
public class ReconciliationGrpcService extends ReconciliationServiceGrpc.ReconciliationServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationGrpcService.class);

    private final ReconciliationGrpcMapper mapper;
    private final ReconciliationFacade reconciliations;
    private final BillingOperationMetrics metrics;

    public ReconciliationGrpcService(ReconciliationGrpcMapper mapper, ReconciliationFacade reconciliations,
            BillingOperationMetrics metrics) {
        this.mapper = mapper;
        this.reconciliations = reconciliations;
        this.metrics = metrics;
    }

    @Override
    public void importStatement(ImportStatementRequest request, StreamObserver<ImportStatementResponse> observer) {
        unary("ImportStatement", observer, () -> {
            var accountId = mapper.toAccountId(request.getCompanyId(), request.getAccountId());
            var result = reconciliations.importAll(request.getCompanyId(), accountId, mapper.toRows(request),
                request.getValidateOnly(), currentAuthorization());
            if (!request.getValidateOnly()) {
                log.info("ImportStatement: companyId={}, accountId={}, new={}, existing={}", request.getCompanyId(),
                    accountId, result.newCount(), result.existing().size());
            }
            return mapper.toResponse(result);
        });
    }

    @Override
    public void getReconciliation(GetReconciliationRequest request, StreamObserver<ReconciliationResponse> observer) {
        unary("GetReconciliation", observer, () -> {
            var period = mapper.toPeriod(request);
            var paging = mapper.toPaging(request.getPage(), request.getSize());
            return mapper.toResponse(reconciliations.get(period, mapper.toOnlyReconciled(request.getStatus()),
                paging.page(), paging.size(), currentAuthorization()), period.accountId());
        });
    }

    @Override
    public void listUnreconciledMovements(ListUnreconciledMovementsRequest request,
            StreamObserver<ListUnreconciledMovementsResponse> observer) {
        unary("ListUnreconciledMovements", observer, () -> {
            var period = mapper.toPeriod(request);
            var paging = mapper.toPaging(request.getPage(), request.getSize());
            return mapper.toResponse(reconciliations.pendingMovements(period, mapper.toSearch(request), paging.page(),
                paging.size(), currentAuthorization()), period.accountId());
        });
    }

    @Override
    public void reconcileLine(ReconcileLineRequest request, StreamObserver<StatementLine> observer) {
        unary("ReconcileLine", observer, () -> {
            var accountId = mapper.toAccountId(request.getCompanyId(), request.getAccountId());
            var lineId = mapper.toLineId(request.getLineId());
            var line = reconciliations.reconcile(request.getCompanyId(), accountId, lineId,
                mapper.toMovementIds(request.getMovementIdsList()), currentAuthorization());
            log.info("ReconcileLine: companyId={}, lineId={}, movements={}", request.getCompanyId(), lineId,
                line.movements().size());
            return mapper.toLine(line, accountId);
        });
    }

    @Override
    public void reconcileSuggested(ReconciliationPeriodRequest request, StreamObserver<ReconciliationCount> observer) {
        unary("ReconcileSuggested", observer, () -> {
            var period = mapper.toPeriod(request);
            return count("ReconcileSuggested", request,
                reconciliations.reconcileSuggested(period, currentAuthorization()));
        });
    }

    @Override
    public void undoReconciliation(UndoReconciliationRequest request, StreamObserver<StatementLine> observer) {
        unary("UndoReconciliation", observer, () -> {
            var accountId = mapper.toAccountId(request.getCompanyId(), request.getAccountId());
            var line = reconciliations.undo(request.getCompanyId(), accountId, mapper.toLineId(request.getLineId()),
                currentAuthorization());
            log.info("UndoReconciliation: companyId={}, lineId={}", request.getCompanyId(), line.getId());
            return mapper.toLine(new Reconciliation.Line(line, List.of(), null), accountId);
        });
    }

    @Override
    public void deleteStatementLines(ReconciliationPeriodRequest request, StreamObserver<ReconciliationCount> observer) {
        unary("DeleteStatementLines", observer, () -> {
            var period = mapper.toPeriod(request);
            return count("DeleteStatementLines", request,
                reconciliations.deletePending(period, currentAuthorization()));
        });
    }

    private static ReconciliationCount count(String operation, ReconciliationPeriodRequest request, int count) {
        log.info("{}: companyId={}, accountId={}, count={}", operation, request.getCompanyId(), request.getAccountId(), count);
        return ReconciliationCount.newBuilder().setCount(count).build();
    }

    private static String currentAuthorization() {
        return "Bearer " + GrpcSecurityContext.getJwt().getTokenValue();
    }

    private <T> void unary(String operation, StreamObserver<T> observer, Supplier<T> action) {
        GrpcUnaryHandler.unary(log, operation, observer, action, new GrpcUnaryHandler.Listener<T>() {
            @Override
            public void recordSuccess(T response, Duration elapsed) {
                metrics.recordSuccess(operation, elapsed);
            }

            @Override
            public void recordFailure(ErrorCode code, Duration elapsed) {
                metrics.recordFailure(operation, code, elapsed);
            }
        });
    }
}
