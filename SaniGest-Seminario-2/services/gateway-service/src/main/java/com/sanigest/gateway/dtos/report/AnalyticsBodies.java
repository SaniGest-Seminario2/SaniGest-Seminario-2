package com.sanigest.gateway.dtos.report;

import com.sanigest.contract.analytics.v1.ItemType;
import com.sanigest.contract.analytics.v1.PurchaseType;
import com.sanigest.gateway.openapi.AllowedValues;

import java.util.List;

import org.jspecify.annotations.Nullable;

/** Analytics REST responses ({@code /companies/{companyId}/analytics/...}). Money and quantities as decimal text. */
public final class AnalyticsBodies {

    private AnalyticsBodies() {}

    /** Effective range, with the default values already applied. */
    public record Range(String from, String to) {}

    public record SalesTotals(long count, String subtotal, String discount, String itbis, String total, String cash,
            String credit, String averageTicket) {}

    public record PurchaseTotals(long count, String total, String purchases, String expenses, String assets) {}

    public record Summary(Range range, SalesTotals sales, PurchaseTotals purchases, String net) {}

    public record DailySale(String day, long count, String total, String cash, String credit) {}

    public record DailySales(Range range, List<DailySale> days) {}

    public record DailyPurchase(String day, @AllowedValues(of = PurchaseType.class) String type, long count,
        String total) {}

    public record DailyPurchases(Range range, List<DailyPurchase> days) {}

    /** {@code projected} is {@code null} if there is not enough history to estimate. */
    public record SalesProjection(
        Range month,
        String asOf,
        String actual,
        @Nullable String projected,
        String previousMonth,
        int historyDays
    ) {}

    public record SalesDrop(Range period, String total, String expected) {}

    public record InactiveCustomer(String customerId, String lastPurchase, int daysSince, int usualIntervalDays,
            String total) {}

    /** {@code salesDrop} is {@code null} if there is no drop or if it could not be evaluated ({@code salesEvaluated}). */
    public record Alerts(String asOf, boolean salesEvaluated, @Nullable SalesDrop salesDrop, long inactiveCustomerCount,
            List<InactiveCustomer> inactiveCustomers) {}

    public record TopProduct(
        String productId,
        String productName,
        @AllowedValues(of = ItemType.class) String itemType,
        String quantity,
        String total
    ) {}

    /** @param hasVariants some variant was sold in the range: grouping them changes something */
    public record TopProducts(Range range, List<TopProduct> products, boolean hasVariants) {}
}
