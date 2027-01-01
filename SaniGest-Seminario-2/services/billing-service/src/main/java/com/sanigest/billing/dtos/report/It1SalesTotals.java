package com.sanigest.billing.dtos.report;

import com.sanigest.billing.enums.type.IncomeType;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.billing.enums.type.ProductType;

import java.math.BigDecimal;

/** Rows of the IT-1's sales, already added up by the database. The amounts are without taxes. */
public final class It1SalesTotals {

    private It1SalesTotals() {}

    /** {@code total} includes the taxes. {@code method} and {@code incomeType} are {@code null} in those from before they were requested. */
    public record Sales(InvoiceReceiptType type, PaymentCondition condition, PaymentMethod method, IncomeType incomeType,
        long count, BigDecimal net, BigDecimal total) {}

    /** @param late more than 30 days old; {@code null}, meaning no, in those from before the rule */
    public record Notes(Boolean late, IncomeType incomeType, long count, BigDecimal net) {}

    public record Lines(InvoiceReceiptType receiptType, BigDecimal rate, boolean itbisExempt, ProductType productType,
        IncomeType incomeType, BigDecimal net, BigDecimal itbis) {}
}
