package com.sanigest.gateway.controllers.invoice;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.fetchResponse;

import com.sanigest.contract.billing.v1.GetInvoiceRequest;
import com.sanigest.contract.billing.v1.InvoiceResponse;
import com.sanigest.contract.company.v1.CompanyResponse;
import com.sanigest.contract.company.v1.GetCompanyRequest;
import com.sanigest.contract.document.v1.DocumentFormat;
import com.sanigest.contract.document.v1.DocumentTemplate;
import com.sanigest.contract.document.v1.RenderDocumentRequest;
import com.sanigest.gateway.dtos.invoice.InvoiceBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.invoice.InvoiceDocumentMapper;
import com.sanigest.gateway.mappers.invoice.InvoiceDocumentMapper.InvoiceDocument;
import com.sanigest.gateway.mappers.invoice.InvoiceRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.billing.InvoiceServiceClient;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.grpc.document.DocumentServiceClient;
import com.sanigest.grpc.document.RenderedDocument;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/**
 * An invoice as a file. Billing Service answers first, with the user's {@code Authorization}, and requires
 * {@code INVOICES_READ}: without it nothing is rendered. Document Service only receives what Billing Service returned.
 */
@RestController
@RequestMapping("/companies/{companyId}/invoices/{invoiceId}/file")
public class InvoiceFileGatewayController {

    static final String FORMATS = "PDF, TICKET, XLSX";
    /** The DGII requires it for tax receipts, whatever the language of the user or the company. */
    private static final String LANGUAGE = "es-DO";

    private final InvoiceServiceClient invoices;
    private final CompanyServiceClient companies;
    private final DocumentServiceClient documents;
    private final JsonMapper json;

    public InvoiceFileGatewayController(InvoiceServiceClient invoices, CompanyServiceClient companies,
            DocumentServiceClient documents, JsonMapper json) {
        this.invoices = invoices;
        this.companies = companies;
        this.documents = documents;
        this.json = json;
    }

    /** {@code format}: {@code PDF} (letter, by default), {@code TICKET} (PDF on 80 mm paper) or {@code XLSX}. */
    @GetMapping
    @ResponseBodyType(byte[].class)
    public Mono<? extends ResponseEntity<?>> downloadFile(@PathVariable("companyId") String companyId,
            @PathVariable("invoiceId") String invoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "format", required = false) String format) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        long company = validator.companyId(companyId);
        var output = validator.enumParam("format", format, InvoiceFileGatewayController::parse,
            DocumentFormat.DOCUMENT_FORMAT_PDF, FORMATS);
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        var request = GetInvoiceRequest.newBuilder().setCompanyId(company).setInvoiceId(invoiceId).build();
        Mono<RenderedDocument> file = GatewayGrpcCalls.<InvoiceResponse>fetchResponse(
                observer -> invoices.getInvoice(request, authorization, observer))
            .map(InvoiceRestMapper::toDetail)
            .flatMap(invoice -> buildDocument(invoice, company, authorization))
            .flatMap(document -> fetchResponse(observer -> documents.render(RenderDocumentRequest.newBuilder()
                .setCompanyId(company).setTemplate(DocumentTemplate.DOCUMENT_TEMPLATE_INVOICE).setLanguage(LANGUAGE)
                .setFormat(output).setDataJson(json.writeValueAsString(document)).build(), observer)));
        return GatewayGrpcCalls.fileResponse("RenderInvoice", file,
            renderedDocument -> new GatewayGrpcCalls.FileBody(renderedDocument.fileName(),
                renderedDocument.contentType(), renderedDocument.content()));
    }

    private Mono<InvoiceDocument> buildDocument(InvoiceBody invoice, long companyId, String authorization) {
        if (!InvoiceDocumentMapper.needsCompany(invoice)) {
            return Mono.just(InvoiceDocumentMapper.toDocument(invoice, null));
        }
        var request = GetCompanyRequest.newBuilder().setCompanyId(companyId).build();
        return GatewayGrpcCalls.<CompanyResponse>fetchResponse(
                observer -> companies.getCompany(request, authorization, observer))
            .map(company -> InvoiceDocumentMapper.toDocument(invoice, company));
    }

    private static DocumentFormat parse(String value) {
        return switch (value) {
            case "PDF" -> DocumentFormat.DOCUMENT_FORMAT_PDF;
            case "TICKET" -> DocumentFormat.DOCUMENT_FORMAT_TICKET;
            case "XLSX" -> DocumentFormat.DOCUMENT_FORMAT_XLSX;
            default -> null;
        };
    }
}
