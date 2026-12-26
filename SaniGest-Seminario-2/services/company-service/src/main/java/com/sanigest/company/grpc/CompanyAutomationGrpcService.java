package com.sanigest.company.grpc;

import com.sanigest.company.dtos.ReminderSenderView;
import com.sanigest.company.service.CompanySettingsService;
import com.sanigest.contract.company.v1.CompanyAutomationServiceGrpc;
import com.sanigest.contract.company.v1.GetReminderSenderRequest;
import com.sanigest.contract.company.v1.ReminderSenderResponse;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.GrpcUnaryHandler;

import io.grpc.stub.StreamObserver;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Datos de una empresa para las tareas programadas de otros servicios.
 * <b>Sin usuario</b>: la única autorización es la matriz {@code service-auth}, que solo admite a Billing Service. No añadir aquí
 * nada que un usuario pueda pedir.
 */
@Component
public class CompanyAutomationGrpcService extends CompanyAutomationServiceGrpc.CompanyAutomationServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(CompanyAutomationGrpcService.class);

    private final CompanySettingsService settings;

    public CompanyAutomationGrpcService(CompanySettingsService settings) {
        this.settings = settings;
    }

    @Override
    public void getReminderSender(GetReminderSenderRequest request, StreamObserver<ReminderSenderResponse> observer) {
        GrpcUnaryHandler.<ReminderSenderResponse>unary(log, "GetReminderSender", observer, () -> {
            if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
            return settings.reminderSender(request.getCompanyId()).map(CompanyAutomationGrpcService::response)
                .orElseGet(ReminderSenderResponse::getDefaultInstance);
        });
    }

    private static ReminderSenderResponse response(ReminderSenderView sender) {
        return ReminderSenderResponse.newBuilder().setAllowed(true).setDisplayName(sender.displayName())
            .setEmail(orEmpty(sender.email())).setTaxId(orEmpty(sender.taxId())).build();
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }
}
