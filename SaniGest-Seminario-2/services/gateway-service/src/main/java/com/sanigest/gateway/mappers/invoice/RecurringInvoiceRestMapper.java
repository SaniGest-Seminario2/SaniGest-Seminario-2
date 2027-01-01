package com.sanigest.gateway.mappers.invoice;

import static com.sanigest.gateway.mappers.invoice.InvoiceRestMapper.domainName;
import static com.sanigest.gateway.mappers.invoice.InvoiceRestMapper.emptyToNull;
import static com.sanigest.gateway.mappers.invoice.InvoiceRestMapper.toInstant;

import com.sanigest.contract.billing.v1.ListRecurringInvoicesResponse;
import com.sanigest.contract.billing.v1.RecurrenceFrequency;
import com.sanigest.contract.billing.v1.RecurringInvoiceResponse;
import com.sanigest.contract.billing.v1.RecurringInvoiceStatus;
import com.sanigest.gateway.dtos.invoice.InvoiceAmountsBody;
import com.sanigest.gateway.dtos.invoice.RecurringInvoiceBody;
import com.sanigest.gateway.dtos.invoice.RecurringInvoicePageBody;

/** REST ↔ gRPC translation of recurring invoices, with the conventions of {@link InvoiceRestMapper}. */
public final class RecurringInvoiceRestMapper {

    public static final String LIST_STATUSES = "ACTIVE, PAUSED, FINISHED";
    /** The ones the user chooses. */
    public static final String STATUSES = "ACTIVE, PAUSED";
    public static final String FREQUENCIES = "MONTHLY, BIMONTHLY, QUARTERLY, SEMIANNUAL, ANNUAL";

    private static final String STATUS = "RECURRING_INVOICE_STATUS_";
    private static final String FREQUENCY = "RECURRENCE_FREQUENCY_";

    private RecurringInvoiceRestMapper() {}

    public static RecurringInvoiceStatus parseListStatus(String value) {
        return InvoiceRestMapper.parse(value, STATUS, RecurringInvoiceStatus.class,
            RecurringInvoiceStatus.RECURRING_INVOICE_STATUS_UNSPECIFIED);
    }

    public static RecurringInvoiceStatus parseStatus(String value) {
        var status = parseListStatus(value);
        return status == RecurringInvoiceStatus.RECURRING_INVOICE_STATUS_FINISHED ? null : status;
    }

    public static RecurrenceFrequency parseFrequency(String value) {
        return InvoiceRestMapper.parse(value, FREQUENCY, RecurrenceFrequency.class,
            RecurrenceFrequency.RECURRENCE_FREQUENCY_UNSPECIFIED);
    }

    public static RecurringInvoiceBody toDetail(RecurringInvoiceResponse response) {
        return new RecurringInvoiceBody(response.getId(), response.getCompanyId(),
            domainName(response.getStatus(), STATUS), response.getCustomerId(),
            response.getCustomerName(), emptyToNull(response.getCustomerTaxId()),
            domainName(response.getFrequency(), FREQUENCY),
            emptyToNull(response.getNextDate()), emptyToNull(response.getEndDate()), response.getCreditDays(),
            emptyToNull(response.getNotes()),
            response.getLinesList().stream().map(InvoiceRestMapper::toLine).toList(),
            new InvoiceAmountsBody(response.getSubtotal(), response.getDiscount(), response.getItbis(),
                response.getTotal()),
            InvoiceRestMapper.toDocumentRef(response.getLastInvoiceId(), response.getLastInvoiceNumber()),
            response.getVersion(),
            toInstant(response.getCreatedAt()), toInstant(response.getUpdatedAt()),
            InvoiceRestMapper.incomeType(response.getIncomeType()));
    }

    public static RecurringInvoicePageBody toPage(ListRecurringInvoicesResponse response) {
        var page = response.getPage();
        return new RecurringInvoicePageBody(response.getRecurringInvoicesList().stream()
            .map(recurringInvoiceSummary -> new RecurringInvoicePageBody.Item(recurringInvoiceSummary.getId(),
                domainName(recurringInvoiceSummary.getStatus(), STATUS), recurringInvoiceSummary.getCustomerName(),
                domainName(recurringInvoiceSummary.getFrequency(), FREQUENCY),
                emptyToNull(recurringInvoiceSummary.getNextDate()), recurringInvoiceSummary.getTotal())).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }
}
