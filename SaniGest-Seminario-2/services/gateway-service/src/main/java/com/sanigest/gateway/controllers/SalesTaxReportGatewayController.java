package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.billing.v1.SalesTaxReportRequest;
import com.sanigest.gateway.dtos.Report607Body;
import com.sanigest.gateway.dtos.Report608Body;
import com.sanigest.gateway.dtos.TaxReportFileBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.SalesTaxReportRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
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
    @Returns(Report607Body.class)
    public Mono<ResponseEntity<ApiResponse<?>>> sales(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "month", required = false) String month) {
        return read(companyId, authorization, month, "GetSales607", client::getSales607, "Formato 607 obtenido",
            SalesTaxReportRestMapper::report607);
    }

    /** The TXT, inside the response: {@code fileName}, {@code content} and {@code records}. */
    @GetMapping("/607/file")
    @Returns(TaxReportFileBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> salesFile(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "month", required = false) String month) {
        return read(companyId, authorization, month, "ExportSales607", client::exportSales607, "Archivo del 607 generado",
            SalesTaxReportRestMapper::file);
    }

    @GetMapping("/608")
    @Returns(Report608Body.class)
    public Mono<ResponseEntity<ApiResponse<?>>> voided(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "month", required = false) String month) {
        return read(companyId, authorization, month, "GetVoided608", client::getVoided608, "Formato 608 obtenido",
            SalesTaxReportRestMapper::report608);
    }

    /** The TXT, inside the response: {@code fileName}, {@code content} and {@code records}. */
    @GetMapping("/608/file")
    @Returns(TaxReportFileBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> voidedFile(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "month", required = false) String month) {
        return read(companyId, authorization, month, "ExportVoided608", client::exportVoided608, "Archivo del 608 generado",
            SalesTaxReportRestMapper::file);
    }

    private static <T> Mono<ResponseEntity<ApiResponse<?>>> read(String companyId, String authorization, String month,
            String operation, Call<T> call, String message, Function<T, ?> body) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        if (month == null || month.isBlank()) shape.add("month: Es obligatorio");
        var request = SalesTaxReportRequest.newBuilder().setCompanyId(shape.companyId(companyId))
            .setMonth(month == null ? "" : month.strip()).build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary(operation, observer -> call.start(request, authorization, observer), HttpStatus.OK, message, body);
    }

    private interface Call<T> {
        void start(SalesTaxReportRequest request, String authorization, StreamObserver<T> observer);
    }
}
