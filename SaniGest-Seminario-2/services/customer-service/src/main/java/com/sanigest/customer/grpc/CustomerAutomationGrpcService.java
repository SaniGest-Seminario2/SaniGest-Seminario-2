package com.sanigest.customer.grpc;

import com.sanigest.contract.customer.v1.CustomerAutomationServiceGrpc;
import com.sanigest.contract.customer.v1.GetReminderContactRequest;
import com.sanigest.contract.customer.v1.ReminderContactResponse;
import com.sanigest.customer.service.CustomerService;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.errors.grpc.GrpcUnaryHandler;

import io.grpc.stub.StreamObserver;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * A customer's data for other services' scheduled tasks. The response is SENSITIVE: it is not logged. <b>No user</b>: the only
 * authorization is the {@code service-auth} matrix, which only allows Billing Service. Do not add here anything a user could
 * request.
 */
@Component
public class CustomerAutomationGrpcService extends CustomerAutomationServiceGrpc.CustomerAutomationServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(CustomerAutomationGrpcService.class);

    private final CustomerService customers;

    public CustomerAutomationGrpcService(CustomerService customers) {
        this.customers = customers;
    }

    @Override
    public void getReminderContact(GetReminderContactRequest request, StreamObserver<ReminderContactResponse> observer) {
        GrpcUnaryHandler.<ReminderContactResponse>unary(log, "GetReminderContact", observer, () -> {
            if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
            return ReminderContactResponse.newBuilder().setEmail(customers.reminderEmail(request.getCompanyId(),
                customerId(request.getCustomerId())).orElse("")).build();
        });
    }

    private static UUID customerId(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "customerId: mustBeUuid");
        }
    }
}
