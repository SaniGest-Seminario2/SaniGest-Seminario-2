package com.sanigest.customer.grpc;

import com.sanigest.contract.customer.v1.CreateCustomerRequest;
import com.sanigest.contract.customer.v1.CustomerResponse;
import com.sanigest.contract.customer.v1.CustomerServiceGrpc;
import com.sanigest.contract.customer.v1.FindCustomersRequest;
import com.sanigest.contract.customer.v1.FindCustomersResponse;
import com.sanigest.contract.customer.v1.GetCustomerRequest;
import com.sanigest.contract.customer.v1.ImportCustomersRequest;
import com.sanigest.contract.customer.v1.ImportCustomersResponse;
import com.sanigest.contract.customer.v1.ListCustomersRequest;
import com.sanigest.contract.customer.v1.ListCustomersResponse;
import com.sanigest.contract.customer.v1.UpdateCustomerRequest;
import com.sanigest.errors.CommonErrors;
import com.sanigest.customer.mappers.CustomerGrpcMapper;
import com.sanigest.customer.metrics.CustomerOperationMetrics;
import com.sanigest.customer.service.CustomerFacade;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.GrpcUnaryHandler;
import com.sanigest.security.grpc.GrpcSecurityContext;
import com.sanigest.validation.DominicanTaxId;

import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Capa de entrada gRPC. El JWT ya fue validado por {@code GrpcAuthenticationInterceptor} y el servicio llamante por
 * {@code ServiceAuthenticationInterceptor}; aquí se reenvía ese mismo JWT a User y Company Service.
 * <p>
 * La solicitud contiene datos personales: nunca se registra ni su {@code toString()}. Solo IDs, códigos y duración.
 */
@Component
public class CustomerGrpcService extends CustomerServiceGrpc.CustomerServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(CustomerGrpcService.class);
    private static final String CREATE = "CreateCustomer";
    private static final String UPDATE = "UpdateCustomer";
    private static final String IMPORT = "ImportCustomers";
    private static final String FIND = "FindCustomers";
    private static final String GET = "GetCustomer";
    private static final String LIST = "ListCustomers";

    private final CustomerGrpcMapper mapper;
    private final CustomerFacade customers;
    private final CustomerOperationMetrics metrics;

    public CustomerGrpcService(CustomerGrpcMapper mapper, CustomerFacade customers, CustomerOperationMetrics metrics) {
        this.mapper = mapper;
        this.customers = customers;
        this.metrics = metrics;
    }

    /** La respuesta se emite después del commit. */
    @Override
    public void createCustomer(CreateCustomerRequest request, StreamObserver<CustomerResponse> observer) {
        GrpcUnaryHandler.unary(log, CREATE, observer, () -> {
            var command = mapper.toCommand(request);
            return mapper.toResponse(customers.create(command, bearer()));
        }, writeListener(CREATE));
    }

    /** La respuesta se emite después del commit. */
    @Override
    public void updateCustomer(UpdateCustomerRequest request, StreamObserver<CustomerResponse> observer) {
        GrpcUnaryHandler.unary(log, UPDATE, observer,
            () -> mapper.toResponse(customers.update(mapper.toCommand(request), bearer())), writeListener(UPDATE));
    }

    /** La respuesta se emite después del commit. */
    @Override
    public void importCustomers(ImportCustomersRequest request, StreamObserver<ImportCustomersResponse> observer) {
        GrpcUnaryHandler.unary(log, IMPORT, observer, () -> {
            var result = customers.importAll(request.getCompanyId(), mapper.toCommands(request),
                request.getValidateOnly(), bearer());
            if (!request.getValidateOnly()) {
                log.info("{}: companyId={}, new={}, existing={}", IMPORT, request.getCompanyId(), result.newCount(),
                    result.existing().size());
            }
            return mapper.toResponse(result);
        }, readListener(IMPORT));
    }

    @Override
    public void findCustomers(FindCustomersRequest request, StreamObserver<FindCustomersResponse> observer) {
        GrpcUnaryHandler.unary(log, FIND, observer, () -> {
            mapper.validate(request);
            var taxIds = request.getTaxIdsList().stream().map(DominicanTaxId::normalize).filter(Objects::nonNull).toList();
            return mapper.toResponse(customers.find(request.getCompanyId(), taxIds, request.getFullNamesList(), bearer()));
        }, readListener(FIND));
    }

    private GrpcUnaryHandler.Listener<CustomerResponse> writeListener(String operation) {
        return new GrpcUnaryHandler.Listener<>() {
            @Override
            public void succeeded(CustomerResponse response, Duration elapsed) {
                metrics.succeeded(operation, elapsed);
                log.info("{}: companyId={}, customerId={}", operation, response.getCompanyId(), response.getId());
            }

            @Override
            public void failed(ErrorCode code, Duration elapsed) {
                metrics.failed(operation, code, elapsed);
            }
        };
    }

    /** Ficha. Solo lectura. */
    @Override
    public void getCustomer(GetCustomerRequest request, StreamObserver<CustomerResponse> observer) {
        GrpcUnaryHandler.unary(log, GET, observer, () -> {
            if (request.getCompanyId() <= 0) {
                throw CommonErrors.invalidCompanyId();
            }
            var customer = customers.get(request.getCompanyId(), mapper.toCustomerId(request.getCustomerId()),
                bearer());
            return mapper.toResponse(customer);
        }, readListener(GET));
    }

    /** El texto de búsqueda puede ser un documento o teléfono: no se registra. */
    @Override
    public void listCustomers(ListCustomersRequest request, StreamObserver<ListCustomersResponse> observer) {
        GrpcUnaryHandler.unary(log, LIST, observer, () -> {
            var query = mapper.toQuery(request);
            return mapper.toListResponse(customers.list(query, bearer(), mapper::toSummary));
        }, readListener(LIST));
    }

    private static String bearer() {
        return "Bearer " + GrpcSecurityContext.getJwt().getTokenValue();
    }

    /** Solo métricas. */
    private <T> GrpcUnaryHandler.Listener<T> readListener(String operation) {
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
