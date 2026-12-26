package com.sanigest.customer.grpc;

import com.sanigest.contract.customer.v1.CustomerAutomationServiceGrpc;
import com.sanigest.contract.customer.v1.GetReminderContactRequest;
import com.sanigest.contract.customer.v1.ReminderContactResponse;
import com.sanigest.customer.entity.Customer;
import com.sanigest.customer.repository.CustomerRepository;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.GrpcUnaryHandler;
import com.sanigest.errors.ServiceException;

import io.grpc.stub.StreamObserver;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Datos de un cliente para las tareas programadas de otros servicios. La respuesta es SENSIBLE: no se registra.
 * <b>Sin usuario</b>: la única autorización es la matriz {@code service-auth}, que solo admite a Billing Service. No añadir aquí
 * nada que un usuario pueda pedir.
 */
@Component
public class CustomerAutomationGrpcService extends CustomerAutomationServiceGrpc.CustomerAutomationServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(CustomerAutomationGrpcService.class);

    private final CustomerRepository customers;

    public CustomerAutomationGrpcService(CustomerRepository customers) {
        this.customers = customers;
    }

    @Override
    public void getReminderContact(GetReminderContactRequest request, StreamObserver<ReminderContactResponse> observer) {
        GrpcUnaryHandler.<ReminderContactResponse>unary(log, "GetReminderContact", observer, () -> {
            if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
            return ReminderContactResponse.newBuilder().setEmail(customers.findByCompanyIdAndId(request.getCompanyId(),
                customerId(request.getCustomerId())).map(Customer::getEmail).orElse("")).build();
        });
    }

    private static UUID customerId(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "customerId: Debe ser un UUID");
        }
    }
}
