package com.sanigest.gateway.dtos;

import java.util.List;

/** Respuestas REST de analítica ({@code /companies/{companyId}/analytics/...}). Dinero y cantidades como texto decimal. */
public final class AnalyticsBodies {

    private AnalyticsBodies() {}

    /** Rango efectivo, con los valores por defecto ya aplicados. */
    public record Range(String from, String to) {}

    public record SalesTotals(long count, String subtotal, String discount, String itbis, String total, String cash,
            String credit, String averageTicket) {}

    public record PurchaseTotals(long count, String total, String purchases, String expenses, String assets) {}

    public record Summary(Range range, SalesTotals sales, PurchaseTotals purchases, String net) {}

    public record DailySale(String day, long count, String total, String cash, String credit) {}

    public record DailySales(Range range, List<DailySale> days) {}

    public record DailyPurchase(String day, String type, long count, String total) {}

    public record DailyPurchases(Range range, List<DailyPurchase> days) {}

    /** {@code projected} es {@code null} si no hay historial suficiente para estimar. */
    public record SalesProjection(Range month, String asOf, String actual, String projected, String previousMonth,
            int historyDays) {}

    public record SalesDrop(Range period, String total, String expected) {}

    public record InactiveCustomer(String customerId, String lastPurchase, int daysSince, int usualIntervalDays,
            String total) {}

    /** {@code salesDrop} es {@code null} si no hay caída o si no se pudo evaluar ({@code salesEvaluated}). */
    public record Alerts(String asOf, boolean salesEvaluated, SalesDrop salesDrop, long inactiveCustomerCount,
            List<InactiveCustomer> inactiveCustomers) {}

    public record TopProduct(String productId, String productName, String itemType, String quantity, String total) {}

    public record TopProducts(Range range, List<TopProduct> products) {}
}
