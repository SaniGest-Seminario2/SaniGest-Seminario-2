package com.sanigest.gateway.controllers.report;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.billing.v1.SalesTaxReportRequest;
import com.sanigest.gateway.dtos.report.Report607Body;
import com.sanigest.gateway.dtos.report.Report608Body;
import com.sanigest.gateway.dtos.report.TaxReportFileBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.report.SalesTaxReportRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.billing.SalesTaxReportServiceClient;
import com.sanigest.http.response.ApiResponse;

import io.grpc.stub.StreamObserver;

import java.util.function.Function;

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
 * DGII forms 607 and 608. It neither authenticates nor authorizes: it forwards the {@code Authorization} header to Billing
 * Service, which requires {@code REPORTS_READ}, {@code INVOICES_READ} and {@code PAYMENTS_READ}, and {@code REPORTS_EXPORT} for
 * the files. The service validates the month. Reads only. See docs/tax-report-607-608.md.
 */
@RestController
@RequestMapping("/companies/{companyId}/reports")
public class SalesTaxReportGatewayController {

    private final SalesTaxReportServiceClient client;

    public SalesTaxReportGatewayController(SalesTaxReportServiceClient client) {
        this.client = client;
    }

    @GetMapping("/607")
    @ResponseBodyType(Report607Body.class)
    public Mono<ResponseEntity<ApiResponse<?>>> getSalesReport(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "month", required = false) String month) {
        return read(companyId, authorization, month, "GetSales607", client::getSales607, "Form 607 retrieved",
            SalesTaxReportRestMapper::toReport607);
    }

    /** The TXT, inside the response: {@code fileName}, {@code content} and {@code records}. */
    @GetMapping("/607/file")
    @ResponseBodyType(TaxReportFileBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> salesFile(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "month", required = false) String month) {
        return read(companyId, authorization, month, "ExportSales607", client::exportSales607, "607 file generated",
            SalesTaxReportRestMapper::toFile);
    }

    @GetMapping("/608")
    @ResponseBodyType(Report608Body.class)
    public Mono<ResponseEntity<ApiResponse<?>>> getVoidedReport(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "month", required = false) String month) {
        return read(companyId, authorization, month, "GetVoided608", client::getVoided608, "Form 608 retrieved",
            SalesTaxReportRestMapper::toReport608);
    }

    /** The TXT, inside the response: {@code fileName}, {@code content} and {@code records}. */
    @GetMapping("/608/file")
    @ResponseBodyType(TaxReportFileBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> voidedFile(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "month", required = false) String month) {
        return read(companyId, authorization, month, "ExportVoided608", client::exportVoided608, "608 file generated",
            SalesTaxReportRestMapper::toFile);
    }

    private static <T> Mono<ResponseEntity<ApiResponse<?>>> read(String companyId, String authorization, String month,
            String operation, Call<T> call, String message, Function<T, ?> body) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        if (month == null || month.isBlank()) validator.add("month: required");
        var request = SalesTaxReportRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setMonth(month == null ? "" : month.strip()).build();
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return unary(operation, observer -> call.start(request, authorization, observer), HttpStatus.OK, message, body);
    }

    private interface Call<T> {
        void start(SalesTaxReportRequest request, String authorization, StreamObserver<T> observer);
    }
}
