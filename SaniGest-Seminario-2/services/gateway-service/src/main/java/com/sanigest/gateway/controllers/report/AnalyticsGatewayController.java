package com.sanigest.gateway.controllers.report;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.analytics.v1.AlertsRequest;
import com.sanigest.contract.analytics.v1.AnalyticsRangeRequest;
import com.sanigest.contract.analytics.v1.ItemType;
import com.sanigest.contract.analytics.v1.SalesProjectionRequest;
import com.sanigest.contract.analytics.v1.TopProductsRequest;
import com.sanigest.gateway.dtos.report.AnalyticsBodies;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.receivable.ReceivableRestMapper;
import com.sanigest.gateway.mappers.report.AnalyticsRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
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
 * effects: safe to retry.
 */
@RestController
@RequestMapping("/companies/{companyId}/analytics")
public class AnalyticsGatewayController {

    static final String SUMMARY_MESSAGE = "Summary retrieved";
    static final String DAILY_SALES_MESSAGE = "Daily sales retrieved";
    static final String DAILY_PURCHASES_MESSAGE = "Daily purchases retrieved";
    static final String TOP_PRODUCTS_MESSAGE = "Best-selling products retrieved";
    static final String SALES_PROJECTION_MESSAGE = "Sales forecast retrieved";
    static final String ALERTS_MESSAGE = "Alerts retrieved";
    static final int MAX_LIMIT = 50;

    private final AnalyticsServiceClient client;

    public AnalyticsGatewayController(AnalyticsServiceClient client) {
        this.client = client;
    }

    @GetMapping("/summary")
    @ResponseBodyType(AnalyticsBodies.Summary.class)
    public Mono<ResponseEntity<ApiResponse<?>>> getSummary(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = parseRange(validator, companyId, from, to);
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetSummary", observer -> client.getSummary(request, authorization, observer),
            HttpStatus.OK, SUMMARY_MESSAGE, AnalyticsRestMapper::toSummary);
    }

    @GetMapping("/sales/daily")
    @ResponseBodyType(AnalyticsBodies.DailySales.class)
    public Mono<ResponseEntity<ApiResponse<?>>> dailySales(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = parseRange(validator, companyId, from, to);
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetDailySales", observer -> client.getDailySales(request, authorization, observer),
            HttpStatus.OK, DAILY_SALES_MESSAGE, AnalyticsRestMapper::dailySales);
    }

    /** Estimated close of the current month; it does not accept a range. */
    @GetMapping("/sales/projection")
    @ResponseBodyType(AnalyticsBodies.SalesProjection.class)
    public Mono<ResponseEntity<ApiResponse<?>>> salesProjection(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = SalesProjectionRequest.newBuilder().setCompanyId(validator.companyId(companyId)).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetSalesProjection", observer -> client.getSalesProjection(request, authorization, observer),
            HttpStatus.OK, SALES_PROJECTION_MESSAGE, AnalyticsRestMapper::salesProjection);
    }

    /** Drop in sales and customers who stopped buying, as of today; it does not accept a range. */
    @GetMapping("/alerts")
    @ResponseBodyType(AnalyticsBodies.Alerts.class)
    public Mono<ResponseEntity<ApiResponse<?>>> getAlerts(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = AlertsRequest.newBuilder().setCompanyId(validator.companyId(companyId)).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetAlerts", observer -> client.getAlerts(request, authorization, observer),
            HttpStatus.OK, ALERTS_MESSAGE, AnalyticsRestMapper::toAlerts);
    }

    @GetMapping("/purchases/daily")
    @ResponseBodyType(AnalyticsBodies.DailyPurchases.class)
    public Mono<ResponseEntity<ApiResponse<?>>> dailyPurchases(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = parseRange(validator, companyId, from, to);
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetDailyPurchases", observer -> client.getDailyPurchases(request, authorization, observer),
            HttpStatus.OK, DAILY_PURCHASES_MESSAGE, AnalyticsRestMapper::dailyPurchases);
    }

    /** {@code limit} 1–50 (10 by default); {@code itemType} PRODUCT or SERVICE (both if omitted). */
    /** {@code groupVariants}: adds up the variants of an item under it; {@code false} if it is missing. */
    @GetMapping("/products/top")
    @ResponseBodyType(AnalyticsBodies.TopProducts.class)
    public Mono<ResponseEntity<ApiResponse<?>>> topProducts(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "limit", required = false) String limit,
            @RequestParam(value = "itemType", required = false) String itemType,
            @RequestParam(value = "groupVariants", required = false) String groupVariants) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = TopProductsRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setFrom(optionalText(from))
            .setTo(optionalText(to))
            .setLimit(validator.intParam("limit", limit, 1, MAX_LIMIT, 0))
            .setItemType(validator.enumParam("itemType", itemType, AnalyticsRestMapper::parseItemType,
                ItemType.ITEM_TYPE_UNSPECIFIED, AnalyticsRestMapper.ITEM_TYPES))
            .setGroupVariants(validator.enumParam("groupVariants", groupVariants, ReceivableRestMapper::parseBoolean, Boolean.FALSE,
                ReceivableRestMapper.BOOLEANS))
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetTopProducts", observer -> client.getTopProducts(request, authorization, observer),
            HttpStatus.OK, TOP_PRODUCTS_MESSAGE, AnalyticsRestMapper::topProducts);
    }

    private static AnalyticsRangeRequest parseRange(RequestValidator validator, String companyId, String from,
        String to) {
        return AnalyticsRangeRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setFrom(optionalText(from))
            .setTo(optionalText(to))
            .build();
    }

    private static String optionalText(String value) {
        return value == null ? "" : value.strip();
    }
}
