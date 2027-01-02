package com.sanigest.gateway.controllers.invoice;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.ByteString;
import com.google.protobuf.Timestamp;
import com.sanigest.contract.billing.v1.*;
import com.sanigest.contract.company.v1.CompanyResponse;
import com.sanigest.contract.company.v1.CompanyServiceGrpc;
import com.sanigest.contract.company.v1.GetCompanyRequest;
import com.sanigest.contract.document.v1.*;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.billing.InvoiceServiceClient;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.grpc.document.DocumentServiceClient;

import io.grpc.*;
import io.grpc.stub.StreamObserver;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;

import tools.jackson.databind.json.JsonMapper;

/** {@code /companies/{companyId}/invoices/{invoiceId}/file} against simulated Billing, Company and Document Services. */
class InvoiceFileGatewayControllerTest {

    private static final JsonMapper JSON = JsonMapper.shared();
    /** document-service renders this same file in its tests. */
    private static final Path SAMPLE = Path.of("..", "..", "libraries", "document-contract", "samples", "invoice.json");
    private static final byte[] CONTENT = "%PDF-1.7 content".getBytes();

    private final List<RenderDocumentRequest> rendered = Collections.synchronizedList(new ArrayList<>());
    private final List<GetCompanyRequest> companies = Collections.synchronizedList(new ArrayList<>());
    private InvoiceResponse.Builder invoice;
    private Status invoiceFailure;
    private Status documentFailure;

    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        invoice = InvoiceResponse.newBuilder().setId("1").setCompanyId(10).setNumber("FAC-000021")
            .setStatus(InvoiceStatus.INVOICE_STATUS_ISSUED)
            .setReceiptType(InvoiceReceiptType.INVOICE_RECEIPT_TYPE_CREDITO_FISCAL)
            .setNcf("E310000000021").setNcfExpiresOn("2027-12-31").setCustomerId("c")
            .setCustomerName("<script>alert(1)</script>").setCustomerTaxId("101000001")
            .setPaymentCondition(InvoicePaymentCondition.INVOICE_PAYMENT_CONDITION_CREDIT)
            .setPaymentStatus(InvoicePaymentStatus.INVOICE_PAYMENT_STATUS_PENDING)
            .setIncomeType(IncomeType.INCOME_TYPE_OPERATIONS).setIssueDate("2026-12-30").setDueDate("2027-01-29")
            .addLines(line("Laptop", "45000.00", "90000.00", "16200.00", "106200.00").setUnit("UNIT")
                .addAllSerials(List.of("LT14-0001", "LT14-0002")))
            .addLines(line("Mouse", "900.00", "1800.00", "324.00", "2124.00"))
            .setSubtotal("91800.00").setDiscount("0.00").setItbis("16524.00").setTotal("108324.00")
            .setBalance("108324.00").setCredited("0.00").setIsrWithheld("0.00").setItbisWithheld("0.00")
            .setTaxes(SaleTaxes.newBuilder().setSelectiveTax("0.00").setOtherTaxes("0.00").setLegalTip("0.00"))
            .setIssuerName("Tecno Caribe").setIssuerTaxId("131234567")
            .setIssuer(IssuerDetails.newBuilder().setLegalName("Tecno Caribe SRL").setAddress("Av. Churchill 25")
                .setMunicipality("Santo Domingo").setProvince("Distrito Nacional").setEmail("ventas@tecno.test"))
            .setElectronic(ElectronicInvoice.newBuilder()
                .setStatus(ElectronicInvoiceStatus.ELECTRONIC_INVOICE_STATUS_ACCEPTED).setSecurityCode("aB3dE6")
                .setQrUrl("https://ecf.example.test/consulta?e=21").setSimulated(true)
                .setSignedAt(Timestamp.newBuilder().setSeconds(Instant.parse("2026-12-30T17:05:00Z").getEpochSecond())));
        server = new GrpcServer(0, InsecureServerCredentials.create(), new Billing().bindService(),
            new Companies().bindService(), new Documents().bindService()).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        var timeout = Duration.ofSeconds(5);
        webClient = WebTestClient.bindToController(new InvoiceFileGatewayController(new InvoiceServiceClient(channel,
            timeout),
                new CompanyServiceClient(channel, timeout), new DocumentServiceClient(channel, timeout), JSON))
            .webFilter(new ContractCheck(), new CorrelationIdWebFilter())
            .build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    private static InvoiceLine.Builder line(String name, String price, String subtotal, String itbis, String total) {
        return InvoiceLine.newBuilder().setProductId("p").setProductName(name)
            .setProductType(InvoiceProductType.INVOICE_PRODUCT_TYPE_PRODUCT).setQuantity("2").setUnitPrice(price)
            .setDiscountPercent("0.00").setItbisRate("18.00").setSubtotal(subtotal).setDiscount("0.00").setItbis(itbis)
            .setTotal(total);
    }

    private WebTestClient.ResponseSpec get(String query) {
        return webClient.get().uri("/companies/10/invoices/1/file" + query).header("Authorization", "Bearer token")
            .exchange();
    }

    @Test
    void downloadsTheInvoiceAsPdf() throws Exception {
        get("").expectStatus().isOk()
            .expectHeader().contentType("application/pdf")
            .expectHeader().value("Content-Disposition",
                candidate -> assertTrue(candidate.startsWith("attachment;"), candidate))
            .expectHeader().valueEquals("X-Content-Type-Options", "nosniff")
            .expectBody(byte[].class).isEqualTo(CONTENT);

        var request = rendered.getFirst();
        assertEquals(10, request.getCompanyId());
        assertEquals(DocumentTemplate.DOCUMENT_TEMPLATE_INVOICE, request.getTemplate());
        assertEquals(DocumentFormat.DOCUMENT_FORMAT_PDF, request.getFormat());
        assertEquals("es-DO", request.getLanguage());
        assertEquals(JSON.readTree(Files.readString(SAMPLE)), JSON.readTree(request.getDataJson()));
        assertTrue(companies.isEmpty());
    }

    @Test
    void choosesTheFormat() {
        get("?format=TICKET").expectStatus().isOk();
        get("?format=XLSX").expectStatus().isOk();
        assertEquals(List.of(DocumentFormat.DOCUMENT_FORMAT_TICKET, DocumentFormat.DOCUMENT_FORMAT_XLSX),
            rendered.stream().map(RenderDocumentRequest::getFormat).toList());
        get("?format=DOCX").expectStatus().isBadRequest();
        assertEquals(2, rendered.size());
    }

    @Test
    void aDraftShowsTheCompanysCurrentData() {
        invoice.setStatus(InvoiceStatus.INVOICE_STATUS_DRAFT).clearNcf().clearNcfExpiresOn().clearIssuerName()
            .clearIssuerTaxId().clearIssuer().clearElectronic().clearPaymentStatus();
        get("").expectStatus().isOk();
        assertEquals(10, companies.getFirst().getCompanyId());
        var data = JSON.readTree(rendered.getFirst().getDataJson());
        assertTrue(data.get("ncf").isNull());
        assertEquals("{\"name\":\"Demo\",\"legalName\":null,\"taxId\":\"131000001\",\"address\":\"Calle 1, Santiago\",\"email\":null}",
            data.get("issuer").toString());
    }

    @Test
    void withoutPermissionNothingIsRendered() {
        webClient.get().uri("/companies/10/invoices/1/file").exchange().expectStatus().isUnauthorized();
        invoiceFailure = Status.PERMISSION_DENIED;
        get("").expectStatus().isForbidden();
        invoiceFailure = Status.NOT_FOUND;
        get("").expectStatus().isNotFound();
        assertTrue(rendered.isEmpty());
    }

    @Test
    void anErrorOfDocumentServiceIsAResponseAndNotAFile() {
        documentFailure = Status.INVALID_ARGUMENT.withDescription("documentTooManyPages(max=200)");
        get("").expectStatus().isBadRequest().expectBody()
            .jsonPath("$.errors[0].code").isEqualTo("documentTooManyPages");
        documentFailure = Status.DEADLINE_EXCEEDED;
        get("").expectStatus().isEqualTo(504);
        documentFailure = Status.UNAVAILABLE;
        get("").expectStatus().isEqualTo(503);
    }

    private final class Billing extends InvoiceServiceGrpc.InvoiceServiceImplBase {
        @Override
        public void getInvoice(GetInvoiceRequest request, StreamObserver<InvoiceResponse> observer) {
            answer(observer, invoiceFailure, invoice.build());
        }
    }

    private final class Companies extends CompanyServiceGrpc.CompanyServiceImplBase {
        @Override
        public void getCompany(GetCompanyRequest request, StreamObserver<CompanyResponse> observer) {
            companies.add(request);
            answer(observer, null, CompanyResponse.newBuilder().setId(10).setName("Demo").setTaxId("131000001")
                .setAddress("Calle 1").setProvince("Santiago").build());
        }
    }

    private final class Documents extends DocumentServiceGrpc.DocumentServiceImplBase {
        @Override
        public void renderDocument(RenderDocumentRequest request, StreamObserver<RenderDocumentResponse> observer) {
            rendered.add(request);
            if (documentFailure == null) {
                observer.onNext(RenderDocumentResponse.newBuilder().setInfo(DocumentInfo.newBuilder()
                    .setFileName("Factura FAC-000021.pdf").setContentType("application/pdf").setSize(CONTENT.length)).build());
            }
            answer(observer, documentFailure,
                RenderDocumentResponse.newBuilder().setChunk(ByteString.copyFrom(CONTENT)).build());
        }
    }

    private static <T> void answer(StreamObserver<T> observer, Status failure, T response) {
        if (failure != null) {
            observer.onError(failure.asRuntimeException());
            return;
        }
        observer.onNext(response);
        observer.onCompleted();
    }
}
