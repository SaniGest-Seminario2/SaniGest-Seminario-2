package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.analytics.v1.AlertsRequest;
import com.sanigest.contract.analytics.v1.AnalyticsRangeRequest;
import com.sanigest.contract.analytics.v1.ItemType;
import com.sanigest.contract.analytics.v1.SalesProjectionRequest;
import com.sanigest.contract.analytics.v1.TopProductsRequest;
import com.sanigest.gateway.dtos.AnalyticsBodies;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.AnalyticsRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.analytics.AnalyticsServiceClient;
import com.sanigest.http.response.ApiResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Mono;

/**
 * A company's analytics for the dashboard. It neither authenticates nor authorizes: it forwards the
 * {@code Authorization} header to Analytics Service, which validates the JWT and requires {@code REPORTS_READ}. Only
 * the form is validated here (company, integers, enums); the service validates the dates ({@code from}/{@code to},
 * YYYY-MM-DD) and the range. They are all reads without
 * effects: safe to retry. See docs/analytics-api.md.
 */
@RestController
@RequestMapping("/companies/{companyId}/analytics")
public class AnalyticsGatewayController {

    static final String SUMMARY_MESSAGE = "Resumen obtenido";
    static final String DAILY_SALES_MESSAGE = "Ventas por día obtenidas";
    static final String DAILY_PURCHASES_MESSAGE = "Compras por día obtenidas";
    static final String TOP_PRODUCTS_MESSAGE = "Productos más vendidos obtenidos";
    static final String SALES_PROJECTION_MESSAGE = "Proyección de ventas obtenida";
    static final String ALERTS_MESSAGE = "Alertas obtenidas";
    static final int MAX_LIMIT = 50;

    private final AnalyticsServiceClient client;

    public AnalyticsGatewayController(AnalyticsServiceClient client) {
        this.client = client;
    }

    @GetMapping("/summary")
    @Returns(AnalyticsBodies.Summary.class)
    public Mono<ResponseEntity<ApiResponse<?>>> summary(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = range(shape, companyId, from, to);
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("GetSummary", observer -> client.getSummary(request, authorization, observer),
            HttpStatus.OK, SUMMARY_MESSAGE, AnalyticsRestMapper::summary);
    }

    @GetMapping("/sales/daily")
    @Returns(AnalyticsBodies.DailySales.class)
    public Mono<ResponseEntity<ApiResponse<?>>> dailySales(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = range(shape, companyId, from, to);
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("GetDailySales", observer -> client.getDailySales(request, authorization, observer),
            HttpStatus.OK, DAILY_SALES_MESSAGE, AnalyticsRestMapper::dailySales);
    }

    /** Estimated close of the current month; it does not accept a range. */
    @GetMapping("/sales/projection")
    @Returns(AnalyticsBodies.SalesProjection.class)
    public Mono<ResponseEntity<ApiResponse<?>>> salesProjection(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = SalesProjectionRequest.newBuilder().setCompanyId(shape.companyId(companyId)).build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("GetSalesProjection", observer -> client.getSalesProjection(request, authorization, observer),
            HttpStatus.OK, SALES_PROJECTION_MESSAGE, AnalyticsRestMapper::salesProjection);
    }

    /** Drop in sales and customers who stopped buying, as of today; it does not accept a range. */
    @GetMapping("/alerts")
    @Returns(AnalyticsBodies.Alerts.class)
    public Mono<ResponseEntity<ApiResponse<?>>> alerts(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = AlertsRequest.newBuilder().setCompanyId(shape.companyId(companyId)).build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("GetAlerts", observer -> client.getAlerts(request, authorization, observer),
            HttpStatus.OK, ALERTS_MESSAGE, AnalyticsRestMapper::alerts);
    }

    @GetMapping("/purchases/daily")
    @Returns(AnalyticsBodies.DailyPurchases.class)
    public Mono<ResponseEntity<ApiResponse<?>>> dailyPurchases(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = range(shape, companyId, from, to);
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("GetDailyPurchases", observer -> client.getDailyPurchases(request, authorization, observer),
            HttpStatus.OK, DAILY_PURCHASES_MESSAGE, AnalyticsRestMapper::dailyPurchases);
    }

    /** {@code limit} 1–50 (10 by default); {@code itemType} PRODUCT or SERVICE (both if omitted). */
    @GetMapping("/products/top")
    @Returns(AnalyticsBodies.TopProducts.class)
    public Mono<ResponseEntity<ApiResponse<?>>> topProducts(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "limit", required = false) String limit,
            @RequestParam(value = "itemType", required = false) String itemType) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = TopProductsRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setFrom(text(from))
            .setTo(text(to))
            .setLimit(shape.intParam("limit", limit, 1, MAX_LIMIT, 0))
            .setItemType(shape.enumParam("itemType", itemType, AnalyticsRestMapper::parseItemType,
                ItemType.ITEM_TYPE_UNSPECIFIED, AnalyticsRestMapper.ITEM_TYPES))
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("GetTopProducts", observer -> client.getTopProducts(request, authorization, observer),
            HttpStatus.OK, TOP_PRODUCTS_MESSAGE, AnalyticsRestMapper::topProducts);
    }

    private static AnalyticsRangeRequest range(RequestShape shape, String companyId, String from, String to) {
        return AnalyticsRangeRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setFrom(text(from))
            .setTo(text(to))
            .build();
    }

    private static String text(String value) {
        return value == null ? "" : value.strip();
    }
}
