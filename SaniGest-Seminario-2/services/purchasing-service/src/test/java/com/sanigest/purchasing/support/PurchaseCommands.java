package com.sanigest.purchasing.support;

import com.sanigest.purchasing.dtos.command.CashPayment;
import com.sanigest.purchasing.dtos.command.ExpenseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseLineCommand;
import com.sanigest.purchasing.enums.category.AssetCategory;
import com.sanigest.purchasing.enums.category.ExpenseCategory;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.status.ReceptionStatus;
import com.sanigest.purchasing.enums.type.PaymentCondition;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.enums.type.ReceiptType;
import com.sanigest.purchasing.enums.type.SupplierPaymentMethod;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/** Valid commands of purchases, expenses and assets for the tests. */
public final class PurchaseCommands {

    public static final UUID PRODUCT = UUID.fromString("7b0e5c47-2f43-4f0a-9d5e-0c6f2a1b3c4d");
    public static final LocalDate DATE = LocalDate.of(2026, 3, 10);

    public static final UUID ACCOUNT = UUID.fromString("5f0c1f5e-3a52-4c1b-8a55-0d6c1e2f3a4b");
    /** Paid with cash. */
    public static final CashPayment PAID = new CashPayment(SupplierPaymentMethod.CASH, ACCOUNT, null);

    private static final AtomicInteger NCF = new AtomicInteger();

    private PurchaseCommands() {}

    /** Different each time: a supplier does not repeat an NCF. */
    private static String nextNcf() {
        return "B01%08d".formatted(NCF.incrementAndGet());
    }

    /** 2 × 100.00 with a 10 % discount and 18 % ITBIS: subtotal 200.00, discount 20.00, ITBIS 32.40, total 212.40. */
    public static PurchaseCommand purchase(long companyId, UUID supplierId, PurchaseStatus status,
            PaymentCondition condition) {
        return purchase(companyId, supplierId, status, condition, ReceptionStatus.PENDING);
    }

    /** Same as {@link #purchase(long, UUID, PurchaseStatus, PaymentCondition)} with the given reception. */
    public static PurchaseCommand purchase(long companyId, UUID supplierId, PurchaseStatus status,
            PaymentCondition condition, ReceptionStatus reception) {
        return new PurchaseCommand(companyId, PurchaseType.PURCHASE, supplierId, DATE, "F-001",
            ReceiptType.CREDITO_FISCAL, nextNcf(), condition,
            condition == PaymentCondition.CREDIT ? DATE.plusDays(30) : null, null, status,
            List.of(new PurchaseLineCommand(PRODUCT, null, new BigDecimal("2"), new BigDecimal("100.00"),
                new BigDecimal("10"), new BigDecimal("18"))),
            reception, "Principal", null, null, condition == PaymentCondition.CASH ? PAID : null, null, null);
    }

    /** 1000.00 + 18 % = 1180.00. */
    public static PurchaseCommand expense(long companyId, UUID supplierId, PurchaseStatus status) {
        return new PurchaseCommand(companyId, PurchaseType.EXPENSE, supplierId, DATE, null, ReceiptType.CONSUMO,
            null, PaymentCondition.CASH, null, null, status, List.of(), null, null, null,
            new ExpenseCommand(ExpenseCategory.ELECTRICITY, "Electricidad de marzo", new BigDecimal("1000.00"),
                new BigDecimal("18")), PAID, null, null);
    }

    /** 1 × 500.00 without ITBIS = 500.00. */
    public static PurchaseCommand asset(long companyId, UUID supplierId, PurchaseStatus status) {
        return new PurchaseCommand(companyId, PurchaseType.ASSET, supplierId, DATE, null, ReceiptType.OTRO, null,
            PaymentCondition.CASH, null, null, status,
            List.of(new PurchaseLineCommand(null, "Escritorio de oficina", BigDecimal.ONE, new BigDecimal("500"),
                BigDecimal.ZERO, BigDecimal.ZERO)),
            null, null, AssetCategory.FURNITURE, null, PAID, null, null);
    }
}
