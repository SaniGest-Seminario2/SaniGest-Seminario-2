package com.sanigest.gateway.mappers;

import static com.sanigest.gateway.mappers.InvoiceRestMapper.domainName;
import static com.sanigest.gateway.mappers.InvoiceRestMapper.emptyToNull;
import static com.sanigest.gateway.mappers.InvoiceRestMapper.instant;

import com.sanigest.contract.billing.v1.ListRecurringInvoicesResponse;
import com.sanigest.contract.billing.v1.RecurrenceFrequency;
import com.sanigest.contract.billing.v1.RecurringInvoiceResponse;
import com.sanigest.contract.billing.v1.RecurringInvoiceStatus;
import com.sanigest.gateway.dtos.InvoiceAmountsBody;
import com.sanigest.gateway.dtos.RecurringInvoiceBody;
import com.sanigest.gateway.dtos.RecurringInvoicePageBody;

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

    public static RecurringInvoiceBody detail(RecurringInvoiceResponse r) {
        return new RecurringInvoiceBody(r.getId(), r.getCompanyId(), domainName(r.getStatus(), STATUS), r.getCustomerId(),
            r.getCustomerName(), emptyToNull(r.getCustomerTaxId()), domainName(r.getFrequency(), FREQUENCY),
            emptyToNull(r.getNextDate()), emptyToNull(r.getEndDate()), r.getCreditDays(), emptyToNull(r.getNotes()),
            r.getLinesList().stream().map(InvoiceRestMapper::line).toList(),
            new InvoiceAmountsBody(r.getSubtotal(), r.getDiscount(), r.getItbis(), r.getTotal()),
            InvoiceRestMapper.reference(r.getLastInvoiceId(), r.getLastInvoiceNumber()), r.getVersion(),
            instant(r.getCreatedAt()), instant(r.getUpdatedAt()), InvoiceRestMapper.incomeType(r.getIncomeType()));
    }

    public static RecurringInvoicePageBody page(ListRecurringInvoicesResponse r) {
        var page = r.getPage();
        return new RecurringInvoicePageBody(r.getRecurringInvoicesList().stream()
            .map(i -> new RecurringInvoicePageBody.Item(i.getId(), domainName(i.getStatus(), STATUS), i.getCustomerName(),
                domainName(i.getFrequency(), FREQUENCY), emptyToNull(i.getNextDate()), i.getTotal())).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }
}
