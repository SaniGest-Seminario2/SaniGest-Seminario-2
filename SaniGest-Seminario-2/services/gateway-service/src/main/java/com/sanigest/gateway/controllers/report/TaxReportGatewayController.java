package com.sanigest.gateway.controllers.report;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.purchasing.v1.Purchases606Request;
import com.sanigest.gateway.dtos.report.Report606Body;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.report.TaxReportRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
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
 * DGII form 606. It neither authenticates nor authorizes: it forwards the {@code Authorization} header to Purchasing
 * Service, which requires {@code REPORTS_READ}, {@code PURCHASES_READ} and {@code EXPENSES_READ}, and
 * {@code REPORTS_EXPORT} for the file. The service validates the month. Reads only. See docs/tax-report-606.md.
 */
@RestController
@RequestMapping("/companies/{companyId}/reports/606")
public class TaxReportGatewayController {

    static final String READ_MESSAGE = "Form 606 retrieved";
    static final String FILE_MESSAGE = "606 file generated";

    private final PurchaseTaxReportServiceClient client;

    public TaxReportGatewayController(PurchaseTaxReportServiceClient client) {
        this.client = client;
    }

    @GetMapping
    @ResponseBodyType(Report606Body.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "month", required = false) String month) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        var request = toRequest(validator, companyId, month);
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return unary("GetPurchases606", observer -> client.getPurchases606(request, authorization, observer),
            HttpStatus.OK, READ_MESSAGE, TaxReportRestMapper::toReport606);
    }

    /** The TXT, inside the response: {@code fileName}, {@code content} and {@code records}. */
    @GetMapping("/file")
    @ResponseBodyType(Report606Body.File.class)
    public Mono<ResponseEntity<ApiResponse<?>>> downloadFile(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "month", required = false) String month) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        var request = toRequest(validator, companyId, month);
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return unary("ExportPurchases606", observer -> client.exportPurchases606(request, authorization, observer),
            HttpStatus.OK, FILE_MESSAGE, TaxReportRestMapper::toFile);
    }

    private static Purchases606Request toRequest(RequestValidator validator, String companyId, String month) {
        if (month == null || month.isBlank()) validator.add("month: required");
        return Purchases606Request.newBuilder().setCompanyId(validator.companyId(companyId))
            .setMonth(month == null ? "" : month.strip()).build();
    }
}
