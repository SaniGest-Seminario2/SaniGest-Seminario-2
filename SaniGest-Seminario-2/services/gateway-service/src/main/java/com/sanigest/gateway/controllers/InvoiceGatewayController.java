package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.billing.v1.CreateCreditNoteRequest;
import com.sanigest.contract.billing.v1.CreateInvoiceRequest;
import com.sanigest.contract.billing.v1.CreditNoteLineInput;
import com.sanigest.contract.billing.v1.GetInvoiceRequest;
import com.sanigest.contract.billing.v1.GetInvoiceUsageRequest;
import com.sanigest.contract.billing.v1.IncomeType;
import com.sanigest.contract.billing.v1.InvoiceInput;
import com.sanigest.contract.billing.v1.InvoiceLineInput;
import com.sanigest.contract.billing.v1.InvoiceListStatus;
import com.sanigest.contract.billing.v1.InvoicePaymentCondition;
import com.sanigest.contract.billing.v1.InvoiceReceiptType;
import com.sanigest.contract.billing.v1.InvoiceSort;
import com.sanigest.contract.billing.v1.InvoiceStatus;
import com.sanigest.contract.billing.v1.ListCreditNotesRequest;
import com.sanigest.contract.billing.v1.ListInvoicesRequest;
import com.sanigest.contract.billing.v1.PaymentMethod;
import com.sanigest.contract.billing.v1.ResendCreditNoteRequest;
import com.sanigest.contract.billing.v1.ResendElectronicInvoiceRequest;
import com.sanigest.contract.billing.v1.SaleTaxes;
import com.sanigest.contract.billing.v1.UpdateInvoiceRequest;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.InvoiceRestMapper;
import com.sanigest.gateway.mappers.ReceivableRestMapper;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.billing.InvoiceServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.UnsupportedMediaTypeStatusException;

import reactor.core.publisher.Mono;

/**
 * A company's sales invoices. It neither authenticates nor authorizes: it forwards the {@code Authorization} header to
 * Billing Service, which validates the JWT and requires {@code INVOICES_READ} (reading) or {@code INVOICES_CREATE}
 * (creating and editing drafts). Only the form is validated here: JSON types, required fields, enum values and allowed
 * properties. The service validates dates, decimals, ranges, customer, products and rules between fields. See
 * docs/invoice-api.md.
 * <p>
 * {@code ncf} is not accepted in the body: the service assigns it when issuing ({@code campo no permitido}).
 * <p>
 * Creation requires {@code Idempotency-Key} (UUID): after a 504 the client can repeat it with the same key and gets the
 * already created invoice, without spending another NCF. The edit is not retried: repeating it with the same version gets
 * 409.
 */
@RestController
@RequestMapping("/companies/{companyId}/invoices")
public class InvoiceGatewayController {

    static final String CREATED_MESSAGE = "Factura guardada correctamente";
    static final String LISTED_MESSAGE = "Facturas obtenidas";
    static final String READ_MESSAGE = "Factura obtenida";
    static final String UPDATED_MESSAGE = "Factura actualizada correctamente";
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final int MAX_QUERY_LENGTH = 100;
    /** One more than the service's maximum (200): the service reports the limit with its business message. */
    static final int MAX_LINES = 201;

    static final Set<String> PROPERTIES = Set.of("customerId", "receiptType", "paymentCondition", "issueDate",
        "dueDate", "notes", "status", "lines", "paymentMethod", "paymentAccount", "paymentReference",
        "incomeType", "taxes");
    static final Set<String> TAX_PROPERTIES = Set.of("selectiveTax", "otherTaxes", "legalTip");
    static final Set<String> LINE_PROPERTIES = Set.of("productId", "quantity", "unitPrice", "discountPercent",
        "itbisRate", "itbisExempt");

    static final Set<String> CREDIT_NOTE_PROPERTIES = Set.of("invoiceVersion", "reason", "restock", "lines",
        "refundMethod", "refundAccount", "refundReference");
    static final Set<String> CREDIT_NOTE_LINE_PROPERTIES = Set.of("line", "quantity");

    private final InvoiceServiceClient client;

    public InvoiceGatewayController(InvoiceServiceClient client) {
        this.client = client;
    }

    /**
     * Paginated list with {@code summary}; it requires {@code INVOICES_READ}. Filters: {@code search}, {@code status}
     * (PAID, PENDING, PARTIAL, DRAFT), {@code paymentCondition} (CASH, CREDIT), {@code from}/{@code to} (YYYY-MM-DD on
     * the issue date, inclusive), {@code sort} ({@code -issueDate} by default or {@code issueDate}). Read without
     * effects: safe to retry.
     */
    @GetMapping
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "search", required = false) String search,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "paymentCondition", required = false) String paymentCondition,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "sort", required = false) String sort) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        String text = search == null ? "" : search.strip();
        if (text.length() > MAX_QUERY_LENGTH) {
            shape.add("search: No debe superar " + MAX_QUERY_LENGTH + " caracteres");
        }
        var request = ListInvoicesRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0))
            .setQuery(text)
            .setStatus(shape.enumParam("status", status, InvoiceRestMapper::parseListStatus,
                InvoiceListStatus.INVOICE_LIST_STATUS_UNSPECIFIED, InvoiceRestMapper.LIST_STATUSES))
            .setPaymentCondition(shape.enumParam("paymentCondition", paymentCondition,
                InvoiceRestMapper::parsePaymentCondition, InvoicePaymentCondition.INVOICE_PAYMENT_CONDITION_UNSPECIFIED,
                InvoiceRestMapper.PAYMENT_CONDITIONS))
            .setFrom(from == null ? "" : from.strip())
            .setTo(to == null ? "" : to.strip())
            .setSort(shape.enumParam("sort", sort, InvoiceRestMapper::parseSort,
                InvoiceSort.INVOICE_SORT_UNSPECIFIED, InvoiceRestMapper.SORTS))
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ListInvoices", observer -> client.listInvoices(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, InvoiceRestMapper::invoices);
    }

    /**
     * Creation as a draft ({@code status: DRAFT}) or issued ({@code ISSUED}, it gets an NCF); it requires
     * {@code INVOICES_CREATE}.
     * It answers 201 with the record, also when the key had already been used (it is the same invoice).
     */
    @PostMapping
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            String key = "";
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                shape.add(IDEMPOTENCY_KEY + ": Es obligatorio");
            } else {
                key = shape.uuid(IDEMPOTENCY_KEY, idempotencyKey.strip());
            }
            var request = CreateInvoiceRequest.newBuilder()
                .setInvoice(invoiceInput(shape.companyId(companyId), json, shape, Set.of()))
                .setIdempotencyKey(key)
                .build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("CreateInvoice", observer -> client.createInvoice(request, authorization, observer),
                HttpStatus.CREATED, CREATED_MESSAGE, InvoiceRestMapper::detail);
        });
    }

    /**
     * Invoices issued in the current month and those the plan includes ({@code max: null} = no limit); it
     * requires {@code SALES_READ}.
     */
    @GetMapping("/usage")
    public Mono<ResponseEntity<ApiResponse<?>>> usage(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = GetInvoiceUsageRequest.newBuilder().setCompanyId(shape.companyId(companyId)).build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("GetInvoiceUsage", observer -> client.getInvoiceUsage(request, authorization, observer),
            HttpStatus.OK, "Consumo obtenido", InvoiceRestMapper::usage);
    }

    /**
     * Record; it requires {@code INVOICES_READ}. An {@code invoiceId} that is not a UUID is 404, like any invoice that
     * does not exist in the company. Safe to retry.
     */
    @GetMapping("/{invoiceId}")
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("invoiceId") String invoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = GetInvoiceRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setInvoiceId(invoiceId)
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("GetInvoice", observer -> client.getInvoice(request, authorization, observer),
            HttpStatus.OK, READ_MESSAGE, InvoiceRestMapper::detail);
    }

    /**
     * Edit of a <b>draft</b> (also to issue it): the creation body plus {@code version}; it requires
     * {@code INVOICES_CREATE}. 409 if the version is not the current one or if it is already issued: an issued invoice is
     * immutable.
     */
    @PutMapping("/{invoiceId}")
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("invoiceId") String invoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            var request = UpdateInvoiceRequest.newBuilder()
                .setInvoiceId(invoiceId)
                .setInvoice(invoiceInput(shape.companyId(companyId), json, shape, Set.of("version")))
                .setVersion(shape.requiredLong(json, "version"))
                .build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("UpdateInvoice", observer -> client.updateInvoice(request, authorization, observer),
                HttpStatus.OK, UPDATED_MESSAGE, InvoiceRestMapper::detail);
        });
    }

    /**
     * Resends a rejected electronic invoice to the DGII, with another e-NCF; it requires {@code INVOICES_RESEND}. 409 if
     * it is not rejected.
     */
    @PostMapping("/{invoiceId}/electronic/resend")
    public Mono<ResponseEntity<ApiResponse<?>>> resend(@PathVariable("companyId") String companyId,
            @PathVariable("invoiceId") String invoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = ResendElectronicInvoiceRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId)).setInvoiceId(invoiceId).build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ResendElectronicInvoice",
            observer -> client.resendElectronicInvoice(request, authorization, observer),
            HttpStatus.OK, "Factura reenviada a la DGII", InvoiceRestMapper::detail);
    }

    /** An invoice's credit notes, from first to last; it requires {@code INVOICES_READ}. */
    @GetMapping("/{invoiceId}/credit-notes")
    public Mono<ResponseEntity<ApiResponse<?>>> creditNotes(@PathVariable("companyId") String companyId,
            @PathVariable("invoiceId") String invoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = ListCreditNotesRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId)).setInvoiceId(invoiceId).build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ListCreditNotes", observer -> client.listCreditNotes(request, authorization, observer),
            HttpStatus.OK, "Notas de crédito obtenidas", InvoiceRestMapper::creditNotes);
    }

    /**
     * Issues a credit note ({@code invoiceVersion}, {@code reason}, {@code restock}, {@code lines[] {line, quantity}} and, if
     * money has to be refunded, {@code refundMethod}, {@code refundAccount} and {@code refundReference}); it requires
     * {@code INVOICES_CANCEL} and {@code Idempotency-Key}. 409 if the invoice changed.
     */
    @PostMapping("/{invoiceId}/credit-notes")
    public Mono<ResponseEntity<ApiResponse<?>>> createCreditNote(@PathVariable("companyId") String companyId,
            @PathVariable("invoiceId") String invoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, CREDIT_NOTE_PROPERTIES);
            String reason = shape.requiredText(json, "reason");
            var builder = CreateCreditNoteRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setInvoiceId(invoiceId)
                .setInvoiceVersion(shape.requiredLong(json, "invoiceVersion"))
                .setReason(reason == null ? "" : reason)
                .setRestock(shape.requiredBoolean(json, "restock"))
                .setRefundMethod(shape.enumParam("refundMethod", shape.optionalText(json, "refundMethod"),
                    ReceivableRestMapper::parseMethod, PaymentMethod.PAYMENT_METHOD_UNSPECIFIED,
                    ReceivableRestMapper.METHODS))
                .setRefundAccountId(shape.optionalUuid(json, "refundAccount"))
                .setRefundReference(shape.optionalText(json, "refundReference"));
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                shape.add(IDEMPOTENCY_KEY + ": Es obligatorio");
            } else {
                builder.setIdempotencyKey(shape.uuid(IDEMPOTENCY_KEY, idempotencyKey.strip()));
            }
            var lines = shape.objectList(json, "lines", MAX_LINES);
            for (int i = 0; i < lines.size(); i++) {
                var line = lines.get(i);
                if (line == null) continue;
                var lineShape = shape.nested("lines[" + i + "]");
                lineShape.onlyAllowed(line, CREDIT_NOTE_LINE_PROPERTIES);
                builder.addLines(CreditNoteLineInput.newBuilder()
                    .setLine((int) Math.clamp(lineShape.requiredLong(line, "line"), -1, MAX_LINES))
                    .setQuantity(lineShape.optionalText(line, "quantity")));
            }
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("CreateCreditNote",
                observer -> client.createCreditNote(builder.build(), authorization, observer),
                HttpStatus.CREATED, "Nota de crédito emitida", InvoiceRestMapper::creditNote);
        });
    }

    /** Resends a rejected credit note to the DGII, with another e-NCF; it requires {@code INVOICES_RESEND}. */
    @PostMapping("/credit-notes/{creditNoteId}/electronic/resend")
    public Mono<ResponseEntity<ApiResponse<?>>> resendCreditNote(@PathVariable("companyId") String companyId,
            @PathVariable("creditNoteId") String creditNoteId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = ResendCreditNoteRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId)).setCreditNoteId(creditNoteId).build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ResendCreditNote", observer -> client.resendCreditNote(request, authorization, observer),
            HttpStatus.OK, "Nota de crédito reenviada a la DGII", InvoiceRestMapper::creditNote);
    }

    /** Body common to creation and editing. */
    private static InvoiceInput invoiceInput(long companyId, Map<String, Object> json, RequestShape shape,
            Set<String> extra) {
        var allowed = new HashSet<>(PROPERTIES);
        allowed.addAll(extra);
        shape.onlyAllowed(json, allowed);

        String customerId = shape.requiredText(json, "customerId");
        String issueDate = shape.requiredText(json, "issueDate");
        var builder = InvoiceInput.newBuilder()
            .setCompanyId(companyId)
            .setCustomerId(customerId == null ? "" : customerId)
            .setReceiptType(requiredEnum(shape, json, "receiptType", InvoiceRestMapper::parseReceiptType,
                InvoiceReceiptType.INVOICE_RECEIPT_TYPE_UNSPECIFIED, InvoiceRestMapper.RECEIPT_TYPES))
            .setPaymentCondition(requiredEnum(shape, json, "paymentCondition",
                InvoiceRestMapper::parsePaymentCondition, InvoicePaymentCondition.INVOICE_PAYMENT_CONDITION_UNSPECIFIED,
                InvoiceRestMapper.PAYMENT_CONDITIONS))
            .setIssueDate(issueDate == null ? "" : issueDate)
            .setDueDate(shape.optionalText(json, "dueDate"))
            .setNotes(shape.optionalText(json, "notes"))
            .setPaymentMethod(shape.enumParam("paymentMethod", shape.optionalText(json, "paymentMethod"),
                ReceivableRestMapper::parseMethod, PaymentMethod.PAYMENT_METHOD_UNSPECIFIED,
                ReceivableRestMapper.METHODS))
            .setPaymentAccountId(shape.optionalUuid(json, "paymentAccount"))
            .setPaymentReference(shape.optionalText(json, "paymentReference"))
            .setStatus(requiredEnum(shape, json, "status", InvoiceRestMapper::parseStatus,
                InvoiceStatus.INVOICE_STATUS_UNSPECIFIED, InvoiceRestMapper.STATUSES))
            .setIncomeType(incomeType(shape, json));
        var taxes = shape.optionalObject(json, "taxes");
        if (taxes != null) {
            var taxesShape = shape.nested("taxes");
            taxesShape.onlyAllowed(taxes, TAX_PROPERTIES);
            builder.setTaxes(SaleTaxes.newBuilder()
                .setSelectiveTax(taxesShape.optionalText(taxes, "selectiveTax"))
                .setOtherTaxes(taxesShape.optionalText(taxes, "otherTaxes"))
                .setLegalTip(taxesShape.optionalText(taxes, "legalTip")));
        }
        return builder.addAllLines(lineInputs(json, shape)).build();
    }

    /** A recurring invoice's too. Absent, from operations. */
    static IncomeType incomeType(RequestShape shape, Map<String, Object> json) {
        return shape.enumParam("incomeType", shape.optionalText(json, "incomeType"), InvoiceRestMapper::parseIncomeType,
            IncomeType.INCOME_TYPE_UNSPECIFIED, InvoiceRestMapper.INCOME_TYPES);
    }

    /** A quote's too. */
    static List<InvoiceLineInput> lineInputs(Map<String, Object> json, RequestShape shape) {
        var inputs = new ArrayList<InvoiceLineInput>();
        var lines = shape.objectList(json, "lines", MAX_LINES);
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            if (line == null) continue;
            var lineShape = shape.nested("lines[" + i + "]");
            lineShape.onlyAllowed(line, LINE_PROPERTIES);
            inputs.add(InvoiceLineInput.newBuilder()
                .setProductId(lineShape.optionalText(line, "productId"))
                .setQuantity(lineShape.optionalText(line, "quantity"))
                .setUnitPrice(lineShape.optionalText(line, "unitPrice"))
                .setDiscountPercent(lineShape.optionalText(line, "discountPercent"))
                .setItbisRate(lineShape.optionalText(line, "itbisRate"))
                .setItbisExempt(lineShape.optionalBoolean(line, "itbisExempt")).build());
        }
        return inputs;
    }

    static <E> E requiredEnum(RequestShape shape, Map<String, Object> json, String field,
            Function<String, E> parser, E unspecified, String allowed) {
        String text = shape.requiredText(json, field);
        return text == null ? unspecified : shape.enumParam(field, text, parser, unspecified, allowed);
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Tipo de contenido no soportado",
            "Content-Type: Debe ser application/json");
    }
}
