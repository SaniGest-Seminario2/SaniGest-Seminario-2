package com.sanigest.billing.grpc;

import com.sanigest.billing.mappers.ReceivableGrpcMapper;
import com.sanigest.billing.metrics.BillingOperationMetrics;
import com.sanigest.billing.service.ReceivableFacade;
import com.sanigest.contract.billing.v1.CustomerBalancesResponse;
import com.sanigest.contract.billing.v1.GetCustomerBalancesRequest;
import com.sanigest.contract.billing.v1.GetReceivableRequest;
import com.sanigest.contract.billing.v1.ListReceivablesByCustomerRequest;
import com.sanigest.contract.billing.v1.ListReceivablesByCustomerResponse;
import com.sanigest.contract.billing.v1.ListReceivablesRequest;
import com.sanigest.contract.billing.v1.ListReceivablesResponse;
import com.sanigest.contract.billing.v1.ReceivableResponse;
import com.sanigest.contract.billing.v1.ReceivableServiceGrpc;
import com.sanigest.contract.billing.v1.RegisterPaymentRequest;
import com.sanigest.contract.billing.v1.RegisterPaymentResponse;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.GrpcUnaryHandler;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Capa de entrada gRPC de cuentas por cobrar y cobros. El JWT y el servicio llamante ya fueron validados por los
 * interceptores; aquí se reenvía ese JWT a User y Company Service. Importes, referencias y notas nunca se registran:
 * solo IDs, códigos y duración.
 */
@Component
public class ReceivableGrpcService extends ReceivableServiceGrpc.ReceivableServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(ReceivableGrpcService.class);
    private static final String LIST = "ListReceivables";
    private static final String BY_CUSTOMER = "ListReceivablesByCustomer";
    private static final String GET = "GetReceivable";
    private static final String BALANCES = "GetCustomerBalances";
    private static final String REGISTER = "RegisterPayment";

    private final ReceivableGrpcMapper mapper;
    private final ReceivableFacade receivables;
    private final BillingOperationMetrics metrics;

    public ReceivableGrpcService(ReceivableGrpcMapper mapper, ReceivableFacade receivables,
            BillingOperationMetrics metrics) {
        this.mapper = mapper;
        this.receivables = receivables;
        this.metrics = metrics;
    }

    /** El texto de búsqueda no se registra. */
    @Override
    public void listReceivables(ListReceivablesRequest request, StreamObserver<ListReceivablesResponse> observer) {
        GrpcUnaryHandler.unary(log, LIST, observer, () -> {
            var query = mapper.toQuery(request);
            return mapper.toListResponse(receivables.list(query, bearer(), i -> mapper.toSummary(i, query.today())));
        }, listener(LIST));
    }

    @Override
    public void listReceivablesByCustomer(ListReceivablesByCustomerRequest request,
            StreamObserver<ListReceivablesByCustomerResponse> observer) {
        GrpcUnaryHandler.unary(log, BY_CUSTOMER, observer,
            () -> mapper.toResponse(receivables.byCustomer(mapper.toQuery(request), bearer())), listener(BY_CUSTOMER));
    }

    @Override
    public void getCustomerBalances(GetCustomerBalancesRequest request,
            StreamObserver<CustomerBalancesResponse> observer) {
        GrpcUnaryHandler.unary(log, BALANCES, observer, () -> {
            var ids = mapper.toCustomerIds(request);
            return mapper.toBalancesResponse(receivables.balances(request.getCompanyId(), ids, bearer()));
        }, listener(BALANCES));
    }

    @Override
    public void getReceivable(GetReceivableRequest request, StreamObserver<ReceivableResponse> observer) {
        GrpcUnaryHandler.unary(log, GET, observer, () -> {
            if (request.getCompanyId() <= 0) {
                throw CommonErrors.invalidCompanyId();
            }
            var detail = receivables.get(request.getCompanyId(), mapper.toInvoiceId(request.getInvoiceId()), bearer());
            return mapper.toResponse(detail);
        }, listener(GET));
    }

    /** La respuesta se emite después del commit (o es el cobro ya registrado con la misma clave). */
    @Override
    public void registerPayment(RegisterPaymentRequest request, StreamObserver<RegisterPaymentResponse> observer) {
        GrpcUnaryHandler.unary(log, REGISTER, observer, () -> {
            var command = mapper.toCommand(request);
            var result = receivables.register(command, bearer());
            log.info("{}: companyId={}, invoiceId={}, paymentId={}", REGISTER, command.companyId(),
                command.invoiceId(), result.payment().getId());
            return mapper.toResponse(result);
        }, listener(REGISTER));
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
