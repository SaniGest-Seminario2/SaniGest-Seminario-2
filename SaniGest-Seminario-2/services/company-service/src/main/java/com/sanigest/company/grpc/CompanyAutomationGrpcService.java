package com.sanigest.company.grpc;

import com.sanigest.company.dtos.integration.ReminderSenderView;
import com.sanigest.company.service.CompanySettingsService;
import com.sanigest.contract.company.v1.CompanyAutomationServiceGrpc;
import com.sanigest.contract.company.v1.GetReminderSenderRequest;
import com.sanigest.contract.company.v1.ReminderSenderResponse;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.grpc.GrpcUnaryHandler;

import io.grpc.stub.StreamObserver;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * A company's data for other services' scheduled tasks.
 * <b>No user</b>: the only authorization is the {@code service-auth} matrix, which only allows Billing Service. Do not add here
 * anything a user could request.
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
            return settings.reminderSender(request.getCompanyId()).map(CompanyAutomationGrpcService::toResponse)
                .orElseGet(ReminderSenderResponse::getDefaultInstance);
        });
    }

    private static ReminderSenderResponse toResponse(ReminderSenderView sender) {
        return ReminderSenderResponse.newBuilder().setAllowed(true).setDisplayName(sender.displayName())
            .setEmail(orEmpty(sender.email())).setTaxId(orEmpty(sender.taxId()))
            .setLanguage(sender.language()).build();
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }
}
