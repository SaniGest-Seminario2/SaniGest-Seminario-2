package com.sanigest.gateway.mappers.report;

import com.sanigest.contract.analytics.v1.AlertsResponse;
import com.sanigest.contract.analytics.v1.DailyPurchasesResponse;
import com.sanigest.contract.analytics.v1.DailySalesResponse;
import com.sanigest.contract.analytics.v1.DateRange;
import com.sanigest.contract.analytics.v1.ItemType;
import com.sanigest.contract.analytics.v1.SalesProjectionResponse;
import com.sanigest.contract.analytics.v1.SummaryResponse;
import com.sanigest.contract.analytics.v1.TopProductsResponse;
import com.sanigest.gateway.dtos.report.AnalyticsBodies;

import io.grpc.Status;

import java.util.Locale;

/**
 * REST ↔ gRPC translation of analytics. In REST enums have no prefix ({@code PRODUCT}); in the contract, they do. An
 * unknown value in the response means misaligned contracts (INTERNAL).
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
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    public static AnalyticsBodies.Summary toSummary(SummaryResponse response) {
        var salesTotals = response.getSales();
        var purchaseTotals = response.getPurchases();
        return new AnalyticsBodies.Summary(toRange(response.getRange()),
            new AnalyticsBodies.SalesTotals(salesTotals.getCount(), salesTotals.getSubtotal(),
                salesTotals.getDiscount(), salesTotals.getItbis(),
                salesTotals.getTotal(), salesTotals.getCash(), salesTotals.getCredit(), salesTotals.getAverageTicket()),
            new AnalyticsBodies.PurchaseTotals(purchaseTotals.getCount(), purchaseTotals.getTotal(),
                purchaseTotals.getPurchases(), purchaseTotals.getExpenses(),
                purchaseTotals.getAssets()),
            response.getNet());
    }

    public static AnalyticsBodies.DailySales dailySales(DailySalesResponse response) {
        return new AnalyticsBodies.DailySales(toRange(response.getRange()), response.getDaysList().stream()
            .map(dailySales -> new AnalyticsBodies.DailySale(dailySales.getDay(), dailySales.getCount(),
                dailySales.getTotal(), dailySales.getCash(),
                dailySales.getCredit()))
            .toList());
    }

    public static AnalyticsBodies.DailyPurchases dailyPurchases(DailyPurchasesResponse response) {
        return new AnalyticsBodies.DailyPurchases(toRange(response.getRange()), response.getDaysList().stream()
            .map(dailyPurchases -> new AnalyticsBodies.DailyPurchase(dailyPurchases.getDay(),
                domainName(dailyPurchases.getType(), PURCHASE_TYPE),
                dailyPurchases.getCount(), dailyPurchases.getTotal()))
            .toList());
    }

    public static AnalyticsBodies.TopProducts topProducts(TopProductsResponse response) {
        return new AnalyticsBodies.TopProducts(toRange(response.getRange()), response.getProductsList().stream()
            .map(topProduct -> new AnalyticsBodies.TopProduct(topProduct.getProductId(), topProduct.getProductName(),
                domainName(topProduct.getItemType(), ITEM_TYPE), topProduct.getQuantity(), topProduct.getTotal()))
            .toList(), response.getHasVariants());
    }

    public static AnalyticsBodies.SalesProjection salesProjection(SalesProjectionResponse response) {
        return new AnalyticsBodies.SalesProjection(toRange(response.getMonth()), response.getAsOf(),
            response.getActual(),
            response.hasProjected() ? response.getProjected() : null, response.getPreviousMonth(),
            response.getHistoryDays());
    }

    public static AnalyticsBodies.Alerts toAlerts(AlertsResponse response) {
        var drop = response.getSalesDrop();
        return new AnalyticsBodies.Alerts(response.getAsOf(), response.getSalesEvaluated(),
            response.hasSalesDrop()
                ? new AnalyticsBodies.SalesDrop(toRange(drop.getPeriod()), drop.getTotal(), drop.getExpected()) : null,
            response.getInactiveCustomerCount(), response.getInactiveCustomersList().stream()
                .map(inactiveCustomer -> new AnalyticsBodies.InactiveCustomer(inactiveCustomer.getCustomerId(),
                    inactiveCustomer.getLastPurchase(),
                    inactiveCustomer.getDaysSince(), inactiveCustomer.getUsualIntervalDays(),
                    inactiveCustomer.getTotal()))
                .toList());
    }

    private static AnalyticsBodies.Range toRange(DateRange range) {
        return new AnalyticsBodies.Range(range.getFrom(), range.getTo());
    }

    private static String domainName(Enum<?> value, String prefix) {
        String name = value.name();
        if (!name.startsWith(prefix) || name.equals(prefix + "UNSPECIFIED")) {
            throw Status.INTERNAL.withDescription("Unrecognized response from Analytics Service").asRuntimeException();
        }
        return name.substring(prefix.length());
    }
}
