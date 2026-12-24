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

    public record TopProduct(String productId, String productName, String itemType, String quantity, String total) {}

    public record TopProducts(Range range, List<TopProduct> products) {}
}
