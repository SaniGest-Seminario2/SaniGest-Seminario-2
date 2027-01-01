package com.sanigest.billing.client;

import com.sanigest.billing.dtos.integration.InvoiceSender;
import com.sanigest.billing.entity.embeddable.IssuerDetails;
import com.sanigest.contract.company.v1.GetInvoiceSenderRequest;
import com.sanigest.contract.company.v1.InvoiceSenderResponse;
import com.sanigest.errors.exceptions.RemoteErrors;
import com.sanigest.grpc.company.CompanyServiceClient;

import io.grpc.StatusRuntimeException;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

/**
 * Company data to issue invoices and send them by email ({@code GetInvoiceSender}). With the user's JWT: Company Service
 * requires their {@code COMPANY_READ}, which any member has. Remote call with a deadline: call it outside the transaction.
 * Fail-closed: if Company Service does not answer, the issue fails instead of silently skipping the email.
 */
@Component
public class InvoiceSenderClient {

    private final CompanyServiceClient client;

    public InvoiceSenderClient(CompanyServiceClient client) {
        this.client = Objects.requireNonNull(client, "client");
    }

    /** Prefix of the quotes' number, from the company's settings. */
    public String quotePrefix(long companyId, String authorization) {
        String prefix = blankToNull(fetchSender(companyId, authorization).getQuotePrefix());
        return prefix == null ? "COT-" : prefix;
    }

    /** Prefix of the collection receipts' number, from the company's settings. */
    public String receiptPrefix(long companyId, String authorization) {
        String prefix = blankToNull(fetchSender(companyId, authorization).getReceiptPrefix());
        return prefix == null ? "REC-" : prefix;
    }

    /** @throws com.sanigest.errors.exceptions.ServiceException if Company Service denies, does not answer or fails */
    public InvoiceSender get(long companyId, String authorization) {
        return toSender(fetchSender(companyId, authorization));
    }

    /**
     * Who signs the payment reminders; empty if the company's plan does not include them.
     *
     * @throws com.sanigest.errors.exceptions.ServiceException if Company Service denies, does not answer or
     * fails
     */
    public Optional<InvoiceSender> forReminders(long companyId, String authorization) {
        return Optional.of(fetchSender(companyId, authorization)).filter(InvoiceSenderResponse::getCollectionReminders)
            .map(InvoiceSenderClient::toSender);
    }

    /** Whether the company's plan includes bank reconciliation. */
    public boolean includesBankReconciliation(long companyId, String authorization) {
        return fetchSender(companyId, authorization).getBankReconciliation();
    }

    private static InvoiceSender toSender(InvoiceSenderResponse response) {
        return new InvoiceSender(response.getDisplayName(), blankToNull(response.getEmail()),
                response.getEmailInvoiceOnIssue(), blankToNull(response.getInvoiceFooter()),
                blankToNull(response.getTaxId()), response.getElectronicInvoicing(),
                new IssuerDetails(blankToNull(response.getLegalName()), blankToNull(response.getAddress()),
                    blankToNull(response.getMunicipality()), blankToNull(response.getProvince()),
                    response.getShowContact() ? blankToNull(response.getEmail()) : null),
                Set.copyOf(response.getEnabledReceiptTypesList()), blankToNull(response.getLanguage()));
    }

    private InvoiceSenderResponse fetchSender(long companyId, String authorization) {
        try {
            return client.getInvoiceSender(GetInvoiceSenderRequest.newBuilder().setCompanyId(companyId).build(), authorization);
        } catch (StatusRuntimeException exception) {
            throw RemoteErrors.translate(exception.getStatus(), "companies");
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
