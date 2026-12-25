package com.sanigest.gateway.mappers;

import com.sanigest.contract.analytics.v1.AlertsResponse;
import com.sanigest.contract.analytics.v1.DailyPurchasesResponse;
import com.sanigest.contract.analytics.v1.DailySalesResponse;
import com.sanigest.contract.analytics.v1.DateRange;
import com.sanigest.contract.analytics.v1.ItemType;
import com.sanigest.contract.analytics.v1.SalesProjectionResponse;
import com.sanigest.contract.analytics.v1.SummaryResponse;
import com.sanigest.contract.analytics.v1.TopProductsResponse;
import com.sanigest.gateway.dtos.AnalyticsBodies;

import io.grpc.Status;

import java.util.Locale;

/**
 * Traducción REST ↔ gRPC de analítica. En REST los enums van sin prefijo ({@code PRODUCT}); en el contrato, con él. Un
 * valor desconocido en la respuesta indica contratos desalineados (INTERNAL).
 */
public final class AnalyticsRestMapper {

    public static final String ITEM_TYPES = "PRODUCT, SERVICE";

    private static final String ITEM_TYPE = "ITEM_TYPE_";
    private static final String PURCHASE_TYPE = "PURCHASE_TYPE_";

    private AnalyticsRestMapper() {}

    public static ItemType parseItemType(String value) {
        if (value == null || value.isBlank() || !value.equals(value.toUpperCase(Locale.ROOT))) {
            return null;
        }
        try {
            ItemType parsed = ItemType.valueOf(ITEM_TYPE + value);
            return parsed == ItemType.ITEM_TYPE_UNSPECIFIED ? null : parsed;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public static AnalyticsBodies.Summary summary(SummaryResponse r) {
        var s = r.getSales();
        var p = r.getPurchases();
        return new AnalyticsBodies.Summary(range(r.getRange()),
            new AnalyticsBodies.SalesTotals(s.getCount(), s.getSubtotal(), s.getDiscount(), s.getItbis(),
                s.getTotal(), s.getCash(), s.getCredit(), s.getAverageTicket()),
            new AnalyticsBodies.PurchaseTotals(p.getCount(), p.getTotal(), p.getPurchases(), p.getExpenses(),
                p.getAssets()),
            r.getNet());
    }

    public static AnalyticsBodies.DailySales dailySales(DailySalesResponse r) {
        return new AnalyticsBodies.DailySales(range(r.getRange()), r.getDaysList().stream()
            .map(d -> new AnalyticsBodies.DailySale(d.getDay(), d.getCount(), d.getTotal(), d.getCash(),
                d.getCredit()))
            .toList());
    }

    public static AnalyticsBodies.DailyPurchases dailyPurchases(DailyPurchasesResponse r) {
        return new AnalyticsBodies.DailyPurchases(range(r.getRange()), r.getDaysList().stream()
            .map(d -> new AnalyticsBodies.DailyPurchase(d.getDay(), domainName(d.getType(), PURCHASE_TYPE),
                d.getCount(), d.getTotal()))
            .toList());
    }

    public static AnalyticsBodies.TopProducts topProducts(TopProductsResponse r) {
        return new AnalyticsBodies.TopProducts(range(r.getRange()), r.getProductsList().stream()
            .map(p -> new AnalyticsBodies.TopProduct(p.getProductId(), p.getProductName(),
                domainName(p.getItemType(), ITEM_TYPE), p.getQuantity(), p.getTotal()))
            .toList());
    }

    public static AnalyticsBodies.SalesProjection salesProjection(SalesProjectionResponse r) {
        return new AnalyticsBodies.SalesProjection(range(r.getMonth()), r.getAsOf(), r.getActual(),
            r.hasProjected() ? r.getProjected() : null, r.getPreviousMonth(), r.getHistoryDays());
    }

    public static AnalyticsBodies.Alerts alerts(AlertsResponse r) {
        var drop = r.getSalesDrop();
        return new AnalyticsBodies.Alerts(r.getAsOf(), r.getSalesEvaluated(),
            r.hasSalesDrop()
                ? new AnalyticsBodies.SalesDrop(range(drop.getPeriod()), drop.getTotal(), drop.getExpected()) : null,
            r.getInactiveCustomerCount(), r.getInactiveCustomersList().stream()
                .map(c -> new AnalyticsBodies.InactiveCustomer(c.getCustomerId(), c.getLastPurchase(),
                    c.getDaysSince(), c.getUsualIntervalDays(), c.getTotal()))
                .toList());
    }

    private static AnalyticsBodies.Range range(DateRange range) {
        return new AnalyticsBodies.Range(range.getFrom(), range.getTo());
    }

    private static String domainName(Enum<?> value, String prefix) {
        String name = value.name();
        if (!name.startsWith(prefix) || name.equals(prefix + "UNSPECIFIED")) {
            throw Status.INTERNAL.withDescription("Respuesta de Analytics Service no reconocida").asRuntimeException();
        }
        return name.substring(prefix.length());
    }
}
