package com.sanigest.purchasing.grpc;

import com.sanigest.contract.purchasing.v1.CreatePurchaseRequest;
import com.sanigest.contract.purchasing.v1.GetPurchaseRequest;
import com.sanigest.contract.purchasing.v1.ListPurchasesRequest;
import com.sanigest.contract.purchasing.v1.ListPurchasesResponse;
import com.sanigest.contract.purchasing.v1.PurchaseResponse;
import com.sanigest.contract.purchasing.v1.PurchaseServiceGrpc;
import com.sanigest.contract.purchasing.v1.UpdatePurchaseRequest;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.GrpcUnaryHandler;
import com.sanigest.purchasing.mappers.PurchaseGrpcMapper;
import com.sanigest.purchasing.metrics.PurchasingOperationMetrics;
import com.sanigest.purchasing.service.PurchaseFacade;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Capa de entrada gRPC de compras, gastos y activos. El JWT ya fue validado por {@code GrpcAuthenticationInterceptor}
 * y el servicio llamante por {@code ServiceAuthenticationInterceptor}; aquí se reenvía ese mismo JWT a User, Company y
 * Catalog Service.
 * <p>
 * La solicitud contiene datos fiscales (NCF, importes, notas): nunca se registra ni su {@code toString()}. Solo IDs,
 * códigos y duración.
 */
@Component
public class PurchaseGrpcService extends PurchaseServiceGrpc.PurchaseServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(PurchaseGrpcService.class);
    private static final String CREATE = "CreatePurchase";
    private static final String LIST = "ListPurchases";
    private static final String GET = "GetPurchase";
    private static final String UPDATE = "UpdatePurchase";

    private final PurchaseGrpcMapper mapper;
    private final PurchaseFacade purchases;
    private final PurchasingOperationMetrics metrics;

    public PurchaseGrpcService(PurchaseGrpcMapper mapper, PurchaseFacade purchases,
            PurchasingOperationMetrics metrics) {
        this.mapper = mapper;
        this.purchases = purchases;
        this.metrics = metrics;
    }

    /** La respuesta se emite después del commit (o es el registro ya creado con la misma clave). */
    @Override
    public void createPurchase(CreatePurchaseRequest request, StreamObserver<PurchaseResponse> observer) {
        GrpcUnaryHandler.unary(log, CREATE, observer, () -> {
            var command = mapper.toCommand(request);
            return mapper.toResponse(purchases.create(command, bearer()));
        }, listener(CREATE, true));
    }

    /** El texto de búsqueda no se registra. */
    @Override
    public void listPurchases(ListPurchasesRequest request, StreamObserver<ListPurchasesResponse> observer) {
        GrpcUnaryHandler.unary(log, LIST, observer, () -> {
            var query = mapper.toQuery(request);
            return mapper.toListResponse(purchases.list(query, bearer(), mapper::toSummary));
        }, listener(LIST, false));
    }

    /** Ficha completa, con la versión que exige la edición. */
    @Override
    public void getPurchase(GetPurchaseRequest request, StreamObserver<PurchaseResponse> observer) {
        GrpcUnaryHandler.unary(log, GET, observer, () -> {
            if (request.getCompanyId() <= 0) {
                throw CommonErrors.invalidCompanyId();
            }
            var purchase = purchases.get(request.getCompanyId(), mapper.toPurchaseId(request.getPurchaseId()),
                bearer());
            return mapper.toResponse(purchase);
        }, listener(GET, false));
    }

    /** La respuesta se emite después del commit. */
    @Override
    public void updatePurchase(UpdatePurchaseRequest request, StreamObserver<PurchaseResponse> observer) {
        GrpcUnaryHandler.unary(log, UPDATE, observer, () -> {
            var command = mapper.toCommand(request);
            return mapper.toResponse(purchases.update(command, bearer()));
        }, listener(UPDATE, true));
    }

    private static String bearer() {
        return "Bearer " + GrpcSecurityContext.getJwt().getTokenValue();
    }

    private <T> GrpcUnaryHandler.Listener<T> listener(String operation, boolean write) {
        return new GrpcUnaryHandler.Listener<>() {
            @Override
            public void succeeded(T response, Duration elapsed) {
                metrics.succeeded(operation, elapsed);
                if (write && response instanceof PurchaseResponse purchase) {
                    log.info("{}: companyId={}, purchaseId={}, type={}, status={}", operation,
                        purchase.getCompanyId(), purchase.getId(), purchase.getType(), purchase.getStatus());
                }
            }

            @Override
            public void failed(ErrorCode code, Duration elapsed) {
                metrics.failed(operation, code, elapsed);
            }
        };
    }
}
