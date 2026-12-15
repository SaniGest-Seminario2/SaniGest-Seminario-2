package com.sanigest.customer.grpc;

import com.sanigest.contract.customer.v1.CreateCustomerRequest;
import com.sanigest.contract.customer.v1.CustomerResponse;
import com.sanigest.contract.customer.v1.CustomerServiceGrpc;
import com.sanigest.customer.mappers.CustomerGrpcMapper;
import com.sanigest.customer.metrics.CustomerOperationMetrics;
import com.sanigest.customer.service.CustomerFacade;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ErrorMapper;
import com.sanigest.errors.ServiceException;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.time.Duration;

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
        long started = System.nanoTime();
        CustomerResponse response;
        try {
            var command = mapper.toCommand(request);
            var customer = customers.create(command, "Bearer " + GrpcSecurityContext.getJwt().getTokenValue());
            response = mapper.toResponse(customer);
        } catch (ServiceException e) {
            metrics.failed(CREATE, e.getCode(), elapsed(started));
            log.info("CreateCustomer rechazada: companyId={}, code={}, durationMs={}", request.getCompanyId(),
                e.getCode(), elapsed(started).toMillis());
            observer.onError(ErrorMapper.toGrpc(e));
            return;
        } catch (Exception e) {
            metrics.failed(CREATE, ErrorCode.INTERNAL, elapsed(started));
            // Solo el tipo: el mensaje de una excepción de persistencia podría contener datos del cliente.
            log.error("Error inesperado en CreateCustomer: companyId={}, type={}", request.getCompanyId(),
                e.getClass().getName());
            observer.onError(ErrorMapper.toGrpc(e));
            return;
        }
        metrics.succeeded(CREATE, elapsed(started));
        log.info("CreateCustomer completada: companyId={}, customerId={}, durationMs={}", response.getCompanyId(),
            response.getId(), elapsed(started).toMillis());
        observer.onNext(response);
        observer.onCompleted();
    }

    private static Duration elapsed(long started) {
        return Duration.ofNanos(System.nanoTime() - started);
    }
}
