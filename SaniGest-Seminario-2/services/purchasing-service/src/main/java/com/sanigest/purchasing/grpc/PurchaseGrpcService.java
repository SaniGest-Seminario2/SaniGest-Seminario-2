package com.sanigest.purchasing.grpc;

import com.sanigest.contract.purchasing.v1.CreatePurchaseRequest;
import com.sanigest.contract.purchasing.v1.GetPurchaseRequest;
import com.sanigest.contract.purchasing.v1.ListPurchasesRequest;
import com.sanigest.contract.purchasing.v1.ListPurchasesResponse;
import com.sanigest.contract.purchasing.v1.ListReceptionsRequest;
import com.sanigest.contract.purchasing.v1.ListSupplierNotesRequest;
import com.sanigest.contract.purchasing.v1.PurchaseReceptions;
import com.sanigest.contract.purchasing.v1.PurchaseResponse;
import com.sanigest.contract.purchasing.v1.PurchaseServiceGrpc;
import com.sanigest.contract.purchasing.v1.RegisterReceptionRequest;
import com.sanigest.contract.purchasing.v1.RegisterReceptionResponse;
import com.sanigest.contract.purchasing.v1.RegisterSupplierNoteRequest;
import com.sanigest.contract.purchasing.v1.SupplierNote;
import com.sanigest.contract.purchasing.v1.SupplierNotes;
import com.sanigest.contract.purchasing.v1.UpdatePurchaseRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.grpc.GrpcUnaryHandler;
import com.sanigest.purchasing.mappers.PurchaseGrpcMapper;
import com.sanigest.purchasing.metrics.PurchasingOperationMetrics;
import com.sanigest.purchasing.utils.facade.PurchaseFacade;
import com.sanigest.purchasing.utils.facade.ReceptionFacade;
import com.sanigest.purchasing.utils.facade.SupplierNoteFacade;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * gRPC entry layer of purchases, expenses and assets. The JWT was already validated by
 * {@code GrpcAuthenticationInterceptor} and the calling service by {@code ServiceAuthenticationInterceptor}; here that
 * same JWT is forwarded to User, Company and Catalog Service.
 * <p>
 * The request contains fiscal data (NCF, amounts, notes): neither it nor its {@code toString()} is ever logged. Only
 * IDs, codes and duration.
 */
@Component
public class PurchaseGrpcService extends PurchaseServiceGrpc.PurchaseServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(PurchaseGrpcService.class);
    private static final String CREATE = "CreatePurchase";
    private static final String LIST = "ListPurchases";
    private static final String GET = "GetPurchase";
    private static final String UPDATE = "UpdatePurchase";

    private static final String LIST_RECEPTIONS = "ListReceptions";
    private static final String REGISTER_RECEPTION = "RegisterReception";
    private static final String LIST_NOTES = "ListSupplierNotes";
    private static final String REGISTER_NOTE = "RegisterSupplierNote";

    private final PurchaseGrpcMapper mapper;
    private final PurchaseFacade purchases;
    private final ReceptionFacade receptions;
    private final SupplierNoteFacade notes;
    private final PurchasingOperationMetrics metrics;

    public PurchaseGrpcService(PurchaseGrpcMapper mapper, PurchaseFacade purchases, ReceptionFacade receptions,
            SupplierNoteFacade notes, PurchasingOperationMetrics metrics) {
        this.mapper = mapper;
        this.purchases = purchases;
        this.receptions = receptions;
        this.notes = notes;
        this.metrics = metrics;
    }

    /** The response is emitted after the commit (or it is the document already created with the same key). */
    @Override
    public void createPurchase(CreatePurchaseRequest request, StreamObserver<PurchaseResponse> observer) {
        GrpcUnaryHandler.unary(log, CREATE, observer, () -> {
            var command = mapper.toCommand(request);
            return mapper.toResponse(purchases.create(command, currentAuthorization()));
        }, metricsListener(CREATE, true));
    }

    /** The search text is not logged. */
    @Override
    public void listPurchases(ListPurchasesRequest request, StreamObserver<ListPurchasesResponse> observer) {
        GrpcUnaryHandler.unary(log, LIST, observer, () -> {
            var query = mapper.toQuery(request);
            return mapper.toListResponse(purchases.list(query, currentAuthorization(), mapper::toSummary));
        }, metricsListener(LIST, false));
    }

    /** Full record, with the version that editing requires. */
    @Override
    public void getPurchase(GetPurchaseRequest request, StreamObserver<PurchaseResponse> observer) {
        GrpcUnaryHandler.unary(log, GET, observer, () -> {
            if (request.getCompanyId() <= 0) {
                throw CommonErrors.invalidCompanyId();
            }
            var purchase = purchases.get(request.getCompanyId(), mapper.toPurchaseId(request.getPurchaseId()),
                currentAuthorization());
            return mapper.toResponse(purchase);
        }, metricsListener(GET, false));
    }

    /** The response is emitted after the commit. */
    @Override
    public void updatePurchase(UpdatePurchaseRequest request, StreamObserver<PurchaseResponse> observer) {
        GrpcUnaryHandler.unary(log, UPDATE, observer, () -> {
            var command = mapper.toCommand(request);
            return mapper.toResponse(purchases.update(command, currentAuthorization()));
        }, metricsListener(UPDATE, true));
    }

    @Override
    public void listReceptions(ListReceptionsRequest request, StreamObserver<PurchaseReceptions> observer) {
        GrpcUnaryHandler.unary(log, LIST_RECEPTIONS, observer, () -> {
            if (request.getCompanyId() <= 0) {
                throw CommonErrors.invalidCompanyId();
            }
            return mapper.toResponse(receptions.list(request.getCompanyId(),
                mapper.toReceivablePurchaseId(request.getPurchaseId()), currentAuthorization()));
        }, metricsListener(LIST_RECEPTIONS, false));
    }

    /** The response is emitted after the commit (or it is the receipt of goods already recorded with the same key). */
    @Override
    public void registerReception(RegisterReceptionRequest request, StreamObserver<RegisterReceptionResponse> observer) {
        GrpcUnaryHandler.unary(log, REGISTER_RECEPTION, observer, () -> {
            var command = mapper.toCommand(request);
            return mapper.toResponse(receptions.register(command, currentAuthorization()));
        }, metricsListener(REGISTER_RECEPTION, true));
    }

    @Override
    public void listSupplierNotes(ListSupplierNotesRequest request, StreamObserver<SupplierNotes> observer) {
        GrpcUnaryHandler.unary(log, LIST_NOTES, observer, () -> {
            if (request.getCompanyId() <= 0) {
                throw CommonErrors.invalidCompanyId();
            }
            return mapper.toResponse(notes.list(request.getCompanyId(), mapper.toPurchaseId(request.getPurchaseId()),
                currentAuthorization()));
        }, metricsListener(LIST_NOTES, false));
    }

    /** The response is emitted after the commit (or it is the note already recorded with the same key). */
    @Override
    public void registerSupplierNote(RegisterSupplierNoteRequest request, StreamObserver<SupplierNote> observer) {
        GrpcUnaryHandler.unary(log, REGISTER_NOTE, observer, () -> {
            var command = mapper.toCommand(request);
            return mapper.toResponse(notes.register(command, currentAuthorization()));
        }, metricsListener(REGISTER_NOTE, true));
    }

    private static String currentAuthorization() {
        return "Bearer " + GrpcSecurityContext.getJwt().getTokenValue();
    }

    private <T> GrpcUnaryHandler.Listener<T> metricsListener(String operation, boolean write) {
        return new GrpcUnaryHandler.Listener<>() {
            @Override
            public void recordSuccess(T response, Duration elapsed) {
                metrics.recordSuccess(operation, elapsed);
                if (write && response instanceof PurchaseResponse purchase) {
                    log.info("{}: companyId={}, purchaseId={}, type={}, status={}", operation,
                        purchase.getCompanyId(), purchase.getId(), purchase.getType(), purchase.getStatus());
                } else if (write && response instanceof RegisterReceptionResponse registered) {
                    log.info("{}: purchaseId={}, receptionId={}, status={}", operation,
                        registered.getDetail().getPurchaseId(), registered.getReception().getId(),
                        registered.getDetail().getReceptionStatus());
                } else if (write && response instanceof SupplierNote note) {
                    log.info("{}: noteId={}, kind={}", operation, note.getId(), note.getKind());
                }
            }

            @Override
            public void recordFailure(ErrorCode code, Duration elapsed) {
                metrics.recordFailure(operation, code, elapsed);
            }
        };
    }
}
