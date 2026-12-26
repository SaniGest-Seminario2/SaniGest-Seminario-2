package com.sanigest.purchasing.grpc;

import com.sanigest.contract.purchasing.v1.DeleteOpeningPayableRequest;
import com.sanigest.contract.purchasing.v1.DeleteOpeningPayableResponse;
import com.sanigest.contract.purchasing.v1.GetPayableRequest;
import com.sanigest.contract.purchasing.v1.ImportOpeningPayablesRequest;
import com.sanigest.contract.purchasing.v1.ImportOpeningPayablesResponse;
import com.sanigest.contract.purchasing.v1.ListPayablesBySupplierRequest;
import com.sanigest.contract.purchasing.v1.ListPayablesBySupplierResponse;
import com.sanigest.contract.purchasing.v1.ListPayablesRequest;
import com.sanigest.contract.purchasing.v1.ListPayablesResponse;
import com.sanigest.contract.purchasing.v1.ListWithholdingRatesRequest;
import com.sanigest.contract.purchasing.v1.ListWithholdingRatesResponse;
import com.sanigest.contract.purchasing.v1.PayableResponse;
import com.sanigest.contract.purchasing.v1.PayableServiceGrpc;
import com.sanigest.contract.purchasing.v1.RegisterSupplierPaymentRequest;
import com.sanigest.contract.purchasing.v1.RegisterSupplierPaymentResponse;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.GrpcUnaryHandler;
import com.sanigest.purchasing.mappers.PayableGrpcMapper;
import com.sanigest.purchasing.metrics.PurchasingOperationMetrics;
import com.sanigest.purchasing.service.OpeningPayableFacade;
import com.sanigest.purchasing.service.PayableFacade;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Capa de entrada gRPC de cuentas por pagar y pagos a proveedores. El JWT y el servicio llamante ya fueron validados
 * por los interceptores; aquí se reenvía ese JWT a User y Company Service. Importes, referencias y notas nunca se
 * registran: solo IDs, códigos y duración.
 */
@Component
public class PayableGrpcService extends PayableServiceGrpc.PayableServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(PayableGrpcService.class);
    private static final String LIST = "ListPayables";
    private static final String BY_SUPPLIER = "ListPayablesBySupplier";
    private static final String GET = "GetPayable";
    private static final String RATES = "ListWithholdingRates";
    private static final String REGISTER = "RegisterSupplierPayment";
    private static final String IMPORT_OPENING = "ImportOpeningPayables";
    private static final String DELETE_OPENING = "DeleteOpeningPayable";

    private final PayableGrpcMapper mapper;
    private final PayableFacade payables;
    private final OpeningPayableFacade openings;
    private final PurchasingOperationMetrics metrics;

    public PayableGrpcService(PayableGrpcMapper mapper, PayableFacade payables, OpeningPayableFacade openings,
            PurchasingOperationMetrics metrics) {
        this.mapper = mapper;
        this.payables = payables;
        this.openings = openings;
        this.metrics = metrics;
    }

    /** El texto de búsqueda no se registra. */
    @Override
    public void listPayables(ListPayablesRequest request, StreamObserver<ListPayablesResponse> observer) {
        GrpcUnaryHandler.unary(log, LIST, observer, () -> {
            var query = mapper.toQuery(request);
            return mapper.toListResponse(payables.list(query, bearer(), p -> mapper.toSummary(p, query.today())));
        }, listener(LIST));
    }

    @Override
    public void listPayablesBySupplier(ListPayablesBySupplierRequest request,
            StreamObserver<ListPayablesBySupplierResponse> observer) {
        GrpcUnaryHandler.unary(log, BY_SUPPLIER, observer,
            () -> mapper.toResponse(payables.bySupplier(mapper.toQuery(request), bearer())), listener(BY_SUPPLIER));
    }

    @Override
    public void getPayable(GetPayableRequest request, StreamObserver<PayableResponse> observer) {
        GrpcUnaryHandler.unary(log, GET, observer, () -> {
            var purchaseId = mapper.toPurchaseId(request);
            return mapper.toResponse(payables.get(request.getCompanyId(), purchaseId, bearer()));
        }, listener(GET));
    }

    @Override
    public void listWithholdingRates(ListWithholdingRatesRequest request,
            StreamObserver<ListWithholdingRatesResponse> observer) {
        GrpcUnaryHandler.unary(log, RATES, observer, () -> {
            if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
            return mapper.toRatesResponse(payables.withholdingRates(request.getCompanyId(), bearer()));
        }, listener(RATES));
    }

    /** La respuesta se emite después del commit (o es el pago ya registrado con la misma clave). */
    @Override
    public void registerSupplierPayment(RegisterSupplierPaymentRequest request,
            StreamObserver<RegisterSupplierPaymentResponse> observer) {
        GrpcUnaryHandler.unary(log, REGISTER, observer, () -> {
            var command = mapper.toCommand(request);
            var result = payables.register(command, bearer());
            log.info("{}: companyId={}, purchaseId={}, paymentId={}", REGISTER, command.companyId(),
                command.purchaseId(), result.payment().getId());
            return mapper.toResponse(result);
        }, listener(REGISTER));
    }

    /** La respuesta se emite después del commit. */
    @Override
    public void importOpeningPayables(ImportOpeningPayablesRequest request,
            StreamObserver<ImportOpeningPayablesResponse> observer) {
        GrpcUnaryHandler.unary(log, IMPORT_OPENING, observer, () -> {
            var result = openings.importAll(request.getCompanyId(), mapper.toOpeningPayables(request),
                request.getValidateOnly(), bearer());
            if (!request.getValidateOnly()) {
                log.info("{}: companyId={}, new={}, existing={}", IMPORT_OPENING, request.getCompanyId(), result.newCount(),
                    result.existing().size());
            }
            return mapper.toResponse(result);
        }, listener(IMPORT_OPENING));
    }

    @Override
    public void deleteOpeningPayable(DeleteOpeningPayableRequest request,
            StreamObserver<DeleteOpeningPayableResponse> observer) {
        GrpcUnaryHandler.unary(log, DELETE_OPENING, observer, () -> {
            var purchaseId = mapper.toPurchaseId(request);
            openings.delete(request.getCompanyId(), purchaseId, bearer());
            log.info("{}: companyId={}, purchaseId={}", DELETE_OPENING, request.getCompanyId(), purchaseId);
            return DeleteOpeningPayableResponse.getDefaultInstance();
        }, listener(DELETE_OPENING));
    }

    private static String bearer() {
        return "Bearer " + GrpcSecurityContext.getJwt().getTokenValue();
    }

    private <T> GrpcUnaryHandler.Listener<T> listener(String operation) {
        return new GrpcUnaryHandler.Listener<>() {
            @Override
            public void succeeded(T response, Duration elapsed) {
                metrics.succeeded(operation, elapsed);
            }

            @Override
            public void failed(ErrorCode code, Duration elapsed) {
                metrics.failed(operation, code, elapsed);
            }
        };
    }
}
