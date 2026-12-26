package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.purchasing.v1.Purchases606Request;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.TaxReportRestMapper;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.purchasing.PurchaseTaxReportServiceClient;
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
 * Formato 606 de la DGII. No autentica ni autoriza: reenvía el header {@code Authorization} a Purchasing Service, que exige
 * {@code REPORTS_READ}, {@code PURCHASES_READ} y {@code EXPENSES_READ}, y {@code REPORTS_EXPORT} para el archivo. El mes
 * lo valida el servicio. Solo lecturas. Ver docs/tax-report-606.md.
 */
@RestController
@RequestMapping("/companies/{companyId}/reports/606")
public class TaxReportGatewayController {

    static final String READ_MESSAGE = "Formato 606 obtenido";
    static final String FILE_MESSAGE = "Archivo del 606 generado";

    private final PurchaseTaxReportServiceClient client;

    public TaxReportGatewayController(PurchaseTaxReportServiceClient client) {
        this.client = client;
    }

    @GetMapping
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "month", required = false) String month) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = request(shape, companyId, month);
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("GetPurchases606", observer -> client.getPurchases606(request, authorization, observer),
            HttpStatus.OK, READ_MESSAGE, TaxReportRestMapper::report606);
    }

    /** El TXT, dentro de la respuesta: {@code fileName}, {@code content} y {@code records}. */
    @GetMapping("/file")
    public Mono<ResponseEntity<ApiResponse<?>>> file(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "month", required = false) String month) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = request(shape, companyId, month);
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("ExportPurchases606", observer -> client.exportPurchases606(request, authorization, observer),
            HttpStatus.OK, FILE_MESSAGE, TaxReportRestMapper::file);
    }

    private static Purchases606Request request(RequestShape shape, String companyId, String month) {
        if (month == null || month.isBlank()) shape.add("month: Es obligatorio");
        return Purchases606Request.newBuilder().setCompanyId(shape.companyId(companyId))
            .setMonth(month == null ? "" : month.strip()).build();
    }
}
