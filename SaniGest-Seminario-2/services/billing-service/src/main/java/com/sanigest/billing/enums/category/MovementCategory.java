package com.sanigest.billing.enums.category;

import static com.sanigest.billing.enums.category.CashFlowActivity.FINANCING;
import static com.sanigest.billing.enums.category.CashFlowActivity.INVESTING;
import static com.sanigest.billing.enums.category.CashFlowActivity.OPERATING;

import com.sanigest.billing.enums.type.MovementType;

import java.util.Arrays;
import java.util.List;

/** What money came in or out for, and its section of the cash flow. The names are in {@code texts/movements_*.properties}. */
public enum MovementCategory {
    /** Chosen by whoever records a manual movement, for its type. */
    OWNER_CONTRIBUTION(FINANCING, MovementType.INCOME),
    LOAN_RECEIVED(FINANCING, MovementType.INCOME),
    BANK_INTEREST(OPERATING, MovementType.INCOME),
    OTHER_INCOME(OPERATING, MovementType.INCOME),
    OWNER_WITHDRAWAL(FINANCING, MovementType.EXPENSE),
    LOAN_REPAYMENT(FINANCING, MovementType.EXPENSE),
    BANK_FEES(OPERATING, MovementType.EXPENSE),
    TAX_PAYMENT(OPERATING, MovementType.EXPENSE),
    OTHER_EXPENSE(OPERATING, MovementType.EXPENSE),

    /** Of the sales. */
    CUSTOMER_PAYMENT(OPERATING),
    CASH_SALE(OPERATING),
    CUSTOMER_REFUND(OPERATING),

    /** Of the purchases: the goods, each {@code ExpenseCategory} and each {@code AssetCategory} of Purchasing Service. */
    GOODS_PURCHASE(OPERATING),
    SUPPLIER_REFUND(OPERATING),
    ELECTRICITY(OPERATING),
    RENT(OPERATING),
    TELECOM(OPERATING),
    TRANSPORT(OPERATING),
    MAINTENANCE(OPERATING),
    ADVERTISING(OPERATING),
    PROFESSIONAL_SERVICES(OPERATING),
    OTHER_OPERATING_EXPENSE(OPERATING),
    IT_EQUIPMENT(INVESTING),
    FURNITURE(INVESTING),
    MACHINERY(INVESTING),
    VEHICLES(INVESTING),
    OTHER_ASSET(INVESTING),
    ASSET_REFUND(INVESTING);

    private final CashFlowActivity activity;
    private final MovementType manualType;

    MovementCategory(CashFlowActivity activity) {
        this(activity, null);
    }

    MovementCategory(CashFlowActivity activity, MovementType manualType) {
        this.activity = activity;
        this.manualType = manualType;
    }

    public CashFlowActivity activity() {
        return activity;
    }

    /** Those of a manual movement of that type. An internal transfer has none. */
    public static List<MovementCategory> manual(MovementType type) {
        return Arrays.stream(values()).filter(movementCategory -> movementCategory.manualType == type).toList();
    }
}
