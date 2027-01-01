package com.sanigest.gateway.dtos.invoice;

import com.sanigest.contract.billing.v1.IncomeType;
import com.sanigest.contract.billing.v1.RecurrenceFrequency;
import com.sanigest.contract.billing.v1.RecurringInvoiceStatus;
import com.sanigest.gateway.dtos.common.DocumentRefBody;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * Record of a recurring invoice. {@code status}: ACTIVE, PAUSED or FINISHED; {@code nextDate} is {@code null} if it
 * finished, {@code creditDays} 0 if it is cash and {@code lastInvoice}, the last draft created.
 */
public record RecurringInvoiceBody(
    String id,
    long companyId,
    @AllowedValues(of = RecurringInvoiceStatus.class) String status,
    String customerId,
    String customerName,
    @Nullable String customerTaxId,
    @AllowedValues(of = RecurrenceFrequency.class) String frequency,
    @Nullable String nextDate,
    @Nullable String endDate,
    int creditDays,
    @Nullable String notes,
    List<InvoiceLineBody> lines,
    InvoiceAmountsBody totals,
    @Nullable DocumentRefBody lastInvoice,
    long version,
    Instant createdAt,
    Instant updatedAt,
    @AllowedValues(of = IncomeType.class) String incomeType
) {

    /** Without customer, notes or amounts. */
    @Override
    public String toString() {
        return "RecurringInvoiceBody[id=" + id + ", status=" + status + "]";
    }
}
