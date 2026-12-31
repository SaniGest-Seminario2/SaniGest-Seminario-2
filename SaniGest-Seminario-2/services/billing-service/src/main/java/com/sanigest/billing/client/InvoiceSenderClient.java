package com.sanigest.billing.client;

import com.sanigest.billing.dtos.InvoiceSender;
import com.sanigest.billing.entity.IssuerDetails;
import com.sanigest.contract.company.v1.GetInvoiceSenderRequest;
import com.sanigest.contract.company.v1.InvoiceSenderResponse;
import com.sanigest.errors.RemoteErrors;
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
        String prefix = blankToNull(response(companyId, authorization).getQuotePrefix());
        return prefix == null ? "COT-" : prefix;
    }

    /** Prefix of the collection receipts' number, from the company's settings. */
    public String receiptPrefix(long companyId, String authorization) {
        String prefix = blankToNull(response(companyId, authorization).getReceiptPrefix());
        return prefix == null ? "REC-" : prefix;
    }

    /** @throws com.sanigest.errors.ServiceException if Company Service denies, does not answer or fails */
    public InvoiceSender get(long companyId, String authorization) {
        return sender(response(companyId, authorization));
    }

    /**
     * Who signs the payment reminders; empty if the company's plan does not include them.
     *
     * @throws com.sanigest.errors.ServiceException if Company Service denies, does not answer or
     * fails
     */
    public Optional<InvoiceSender> forReminders(long companyId, String authorization) {
        return Optional.of(response(companyId, authorization)).filter(InvoiceSenderResponse::getCollectionReminders)
            .map(InvoiceSenderClient::sender);
    }

    /** Whether the company's plan includes bank reconciliation. */
    public boolean includesBankReconciliation(long companyId, String authorization) {
        return response(companyId, authorization).getBankReconciliation();
    }

    private static InvoiceSender sender(InvoiceSenderResponse response) {
        return new InvoiceSender(response.getDisplayName(), blankToNull(response.getEmail()),
                response.getEmailInvoiceOnIssue(), blankToNull(response.getInvoiceFooter()),
                blankToNull(response.getTaxId()), response.getElectronicInvoicing(),
                new IssuerDetails(blankToNull(response.getLegalName()), blankToNull(response.getAddress()),
                    blankToNull(response.getMunicipality()), blankToNull(response.getProvince()),
                    response.getShowContact() ? blankToNull(response.getEmail()) : null),
                Set.copyOf(response.getEnabledReceiptTypesList()), blankToNull(response.getLanguage()));
    }

    private InvoiceSenderResponse response(long companyId, String authorization) {
        try {
            return client.getInvoiceSender(GetInvoiceSenderRequest.newBuilder().setCompanyId(companyId).build(), authorization);
        } catch (StatusRuntimeException e) {
            throw RemoteErrors.translate(e.getStatus(), "companies");
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
