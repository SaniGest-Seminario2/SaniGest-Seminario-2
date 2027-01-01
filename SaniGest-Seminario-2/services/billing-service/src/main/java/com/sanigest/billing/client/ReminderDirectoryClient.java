package com.sanigest.billing.client;

import com.sanigest.billing.dtos.integration.InvoiceSender;
import com.sanigest.contract.company.v1.GetReminderSenderRequest;
import com.sanigest.contract.customer.v1.GetReminderContactRequest;
import com.sanigest.errors.exceptions.RemoteErrors;
import com.sanigest.grpc.company.CompanyAutomationClient;
import com.sanigest.grpc.customer.CustomerAutomationClient;

import io.grpc.StatusRuntimeException;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Who an automatic reminder is from and for. <b>No user</b>: only {@code AutomaticReminderService} uses it, with Billing
 * Service's credential. What a person requests goes through {@link InvoiceSenderClient} and {@link CustomerLookupClient}.
 * Remote calls: outside the transaction.
 */
@Component
public class ReminderDirectoryClient {

    private final CompanyAutomationClient companies;
    private final CustomerAutomationClient customers;

    public ReminderDirectoryClient(CompanyAutomationClient companies, CustomerAutomationClient customers) {
        this.companies = companies;
        this.customers = customers;
    }

    /**
     * @return empty if the plan does not include them or the subscription is read-only
     * @throws com.sanigest.errors.exceptions.ServiceException if Company Service does not answer or fails
     */
    public Optional<InvoiceSender> findSender(long companyId) {
        try {
            var sender = companies.getReminderSender(GetReminderSenderRequest.newBuilder().setCompanyId(companyId).build());
            return sender.getAllowed() ? Optional.of(new InvoiceSender(sender.getDisplayName(), blankToNull(sender.getEmail()),
                false, null, blankToNull(sender.getTaxId()), false, null, Set.of(), blankToNull(sender.getLanguage()))) : Optional.empty();
        } catch (StatusRuntimeException exception) {
            throw RemoteErrors.translate(exception.getStatus(), "companies");
        }
    }

    /**
     * @return empty if the customer has no email address
     * @throws com.sanigest.errors.exceptions.ServiceException if Customer Service does not answer or fails
     */
    public Optional<String> customerEmail(long companyId, UUID customerId) {
        try {
            return Optional.ofNullable(blankToNull(customers.getReminderContact(GetReminderContactRequest.newBuilder()
                .setCompanyId(companyId).setCustomerId(customerId.toString()).build()).getEmail()));
        } catch (StatusRuntimeException exception) {
            throw RemoteErrors.translate(exception.getStatus(), "customers");
        }
    }

    private static String blankToNull(String value) {
        return value.isBlank() ? null : value.strip();
    }
}
