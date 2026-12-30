package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.billing.v1.SalesTaxReportRequest;
import com.sanigest.contract.billing.v1.SaveIt1DraftRequest;
import com.sanigest.contract.purchasing.v1.Purchases606Request;
import com.sanigest.gateway.dtos.It1Body;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.It1RestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.billing.SalesTaxReportServiceClient;
import com.sanigest.grpc.purchasing.PurchaseTaxReportServiceClient;
import com.sanigest.http.response.ApiResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Mono;

/**
 * IT-1 draft. It neither authenticates nor authorizes: it forwards the {@code Authorization} header to Billing Service (sales
 * and what was entered by hand) and to Purchasing Service (purchases and withholdings), with the permissions of the 607 and the
 * 606; saving requires {@code REPORTS_EXPORT}.
 * The services validate the month. See docs/tax-report-it1.md.
 */
@RestController
@RequestMapping("/companies/{companyId}/reports/it1")
public class It1GatewayController {

    private final SalesTaxReportServiceClient billing;
    private final PurchaseTaxReportServiceClient purchasing;

    public It1GatewayController(SalesTaxReportServiceClient billing, PurchaseTaxReportServiceClient purchasing) {
        this.billing = billing;
        this.purchasing = purchasing;
    }

    @GetMapping("/sales")
    @Returns(It1Body.Sales.class)
    public Mono<ResponseEntity<ApiResponse<?>>> sales(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "month", required = false) String month) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = SalesTaxReportRequest.newBuilder().setCompanyId(shape.companyId(companyId)).setMonth(month(shape, month)).build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("GetSalesIt1", observer -> billing.getSalesIt1(request, authorization, observer), HttpStatus.OK,
            "Ventas del IT-1 obtenidas", It1RestMapper::sales);
    }

    @GetMapping("/purchases")
    @Returns(It1Body.Purchases.class)
    public Mono<ResponseEntity<ApiResponse<?>>> purchases(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "month", required = false) String month) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = Purchases606Request.newBuilder().setCompanyId(shape.companyId(companyId)).setMonth(month(shape, month)).build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("GetPurchasesIt1", observer -> purchasing.getPurchasesIt1(request, authorization, observer), HttpStatus.OK,
            "Compras del IT-1 obtenidas", It1RestMapper::purchases);
    }

    /** Replaces what was saved for that month. */
    @PutMapping("/draft")
    @Returns(It1Body.Draft.class)
    public Mono<ResponseEntity<ApiResponse<?>>> save(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "month", required = false) String month, @RequestBody It1Body.Draft body) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = SaveIt1DraftRequest.newBuilder().setCompanyId(shape.companyId(companyId)).setMonth(month(shape, month))
            .setDraft(It1RestMapper.toProto(body)).build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("SaveIt1Draft", observer -> billing.saveIt1Draft(request, authorization, observer), HttpStatus.OK,
            "Borrador del IT-1 guardado", It1RestMapper::draft);
    }

    private static String month(RequestShape shape, String month) {
        if (month == null || month.isBlank()) shape.add("month: Es obligatorio");
        return month == null ? "" : month.strip();
    }
}
