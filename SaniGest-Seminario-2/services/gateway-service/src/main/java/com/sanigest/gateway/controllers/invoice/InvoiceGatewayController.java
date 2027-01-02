package com.sanigest.gateway.controllers.invoice;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.billing.v1.CreateCreditNoteRequest;
import com.sanigest.contract.billing.v1.CreateInvoiceRequest;
import com.sanigest.contract.billing.v1.CreditNoteLineInput;
import com.sanigest.contract.billing.v1.FindListPricesRequest;
import com.sanigest.contract.billing.v1.GetInvoiceRequest;
import com.sanigest.contract.billing.v1.GetInvoiceUsageRequest;
import com.sanigest.contract.billing.v1.InvoiceInput;
import com.sanigest.contract.billing.v1.InvoiceListStatus;
import com.sanigest.contract.billing.v1.InvoicePaymentCondition;
import com.sanigest.contract.billing.v1.InvoiceReceiptType;
import com.sanigest.contract.billing.v1.InvoiceSort;
import com.sanigest.contract.billing.v1.InvoiceStatus;
import com.sanigest.contract.billing.v1.ListCreditNotesRequest;
import com.sanigest.contract.billing.v1.ListInvoicesRequest;
import com.sanigest.contract.billing.v1.ListPriceLine;
import com.sanigest.contract.billing.v1.PaymentMethod;
import com.sanigest.contract.billing.v1.ResendCreditNoteRequest;
import com.sanigest.contract.billing.v1.ResendElectronicInvoiceRequest;
import com.sanigest.contract.billing.v1.SaleTaxes;
import com.sanigest.contract.billing.v1.UpdateInvoiceRequest;
import com.sanigest.gateway.dtos.invoice.CreditNoteBody;
import com.sanigest.gateway.dtos.invoice.CustomerPriceBody;
import com.sanigest.gateway.dtos.invoice.InvoiceBody;
import com.sanigest.gateway.dtos.invoice.InvoicePageBody;
import com.sanigest.gateway.dtos.invoice.InvoiceUsageBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.invoice.InvoiceRequestMapper;
import com.sanigest.gateway.mappers.invoice.InvoiceRestMapper;
import com.sanigest.gateway.mappers.receivable.ReceivableRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.billing.InvoiceServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
 * properties. The service validates dates, decimals, ranges, customer, products and rules between fields.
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

    static final String CREATED_MESSAGE = "Invoice saved";
    static final String LISTED_MESSAGE = "Invoices retrieved";
    static final String READ_MESSAGE = "Invoice retrieved";
    static final String UPDATED_MESSAGE = "Invoice updated";

    static final Set<String> PROPERTIES = Set.of("customerId", "receiptType", "paymentCondition", "issueDate",
        "dueDate", "notes", "status", "lines", "paymentMethod", "paymentAccount", "paymentReference",
        "incomeType", "taxes", "warehouseId");
    static final Set<String> TAX_PROPERTIES = Set.of("selectiveTax", "otherTaxes", "legalTip");

    static final Set<String> PRICE_PROPERTIES = Set.of("customerId", "date", "lines");
    static final Set<String> PRICE_LINE_PROPERTIES = Set.of("productId", "quantity");
    private static final int MAX_PRICE_LINES = 200;

    static final Set<String> CREDIT_NOTE_PROPERTIES = Set.of("invoiceVersion", "reason", "restock", "lines",
        "refundMethod", "refundAccount", "refundReference");
    static final Set<String> CREDIT_NOTE_LINE_PROPERTIES = Set.of("line", "quantity", "serials");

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
    @ResponseBodyType(InvoicePageBody.class)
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
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        String text = search == null ? "" : search.strip();
        if (text.length() > RequestValidator.MAX_QUERY_LENGTH) {
            validator.add("search: maxCharactersExceeded(max=" + RequestValidator.MAX_QUERY_LENGTH + ")");
        }
        var request = ListInvoicesRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .setQuery(text)
            .setStatus(validator.enumParam("status", status, InvoiceRestMapper::parseListStatus,
                InvoiceListStatus.INVOICE_LIST_STATUS_UNSPECIFIED, InvoiceRestMapper.LIST_STATUSES))
            .setPaymentCondition(validator.enumParam("paymentCondition", paymentCondition,
                InvoiceRestMapper::parsePaymentCondition, InvoicePaymentCondition.INVOICE_PAYMENT_CONDITION_UNSPECIFIED,
                InvoiceRestMapper.PAYMENT_CONDITIONS))
            .setFrom(from == null ? "" : from.strip())
            .setTo(to == null ? "" : to.strip())
            .setSort(validator.enumParam("sort", sort, InvoiceRestMapper::parseSort,
                InvoiceSort.INVOICE_SORT_UNSPECIFIED, InvoiceRestMapper.SORTS))
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListInvoices", observer -> client.listInvoices(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, InvoiceRestMapper::toInvoices);
    }

    /**
     * Creation as a draft ({@code status: DRAFT}) or issued ({@code ISSUED}, it gets an NCF); it requires
     * {@code INVOICES_CREATE}.
     * It answers 201 with the record, also when the key had already been used (it is the same invoice).
     */
    @PostMapping
    @ResponseBodyType(InvoiceBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = RequestValidator.IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            String key = "";
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                validator.add(RequestValidator.IDEMPOTENCY_KEY + ": required");
            } else {
                key = validator.requireUuid(RequestValidator.IDEMPOTENCY_KEY, idempotencyKey.strip());
            }
            var request = CreateInvoiceRequest.newBuilder()
                .setInvoice(invoiceInput(validator.companyId(companyId), json, validator, Set.of()))
                .setIdempotencyKey(key)
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("CreateInvoice", observer -> client.createInvoice(request, authorization, observer),
                HttpStatus.CREATED, CREATED_MESSAGE, InvoiceRestMapper::toDetail);
        });
    }

    /**
     * What the customer's price lists say on {@code date}, to show it before saving an invoice, a quote or a recurring invoice: an item
     * that does not come has its own price. It requires {@code INVOICES_CREATE}. Read without effects: safe to retry.
     */
    @PostMapping("/prices")
    @ResponseBodyType(value = CustomerPriceBody.class, in = List.class)
    public Mono<ResponseEntity<ApiResponse<?>>> findPrices(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, PRICE_PROPERTIES);
            var request = FindListPricesRequest.newBuilder().setCompanyId(validator.companyId(companyId))
                .setCustomerId(validator.requiredUuid(json, "customerId")).setDate(validator.optionalText(json, "date"));
            var lines = validator.objectList(json, "lines", MAX_PRICE_LINES);
            for (int i = 0; i < lines.size(); i++) {
                if (lines.get(i) == null) continue;
                var line = validator.atPath("lines[" + i + "]");
                line.onlyAllowed(lines.get(i), PRICE_LINE_PROPERTIES);
                request.addLines(ListPriceLine.newBuilder().setProductId(line.requiredUuid(lines.get(i), "productId"))
                    .setQuantity(line.optionalText(lines.get(i), "quantity")));
            }
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("FindListPrices", observer -> client.findListPrices(request.build(), authorization, observer),
                HttpStatus.OK, "Prices retrieved", InvoiceRestMapper::toCustomerPrices);
        });
    }

    /**
     * Invoices issued in the current month and those the plan includes ({@code max: null} = no limit); it
     * requires {@code SALES_READ}.
     */
    @GetMapping("/usage")
    @ResponseBodyType(InvoiceUsageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> getUsage(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = GetInvoiceUsageRequest.newBuilder().setCompanyId(validator.companyId(companyId)).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetInvoiceUsage", observer -> client.getInvoiceUsage(request, authorization, observer),
            HttpStatus.OK, "Usage retrieved", InvoiceRestMapper::toUsage);
    }

    /**
     * Record; it requires {@code INVOICES_READ}. An {@code invoiceId} that is not a UUID is 404, like any invoice that
     * does not exist in the company. Safe to retry.
     */
    @GetMapping("/{invoiceId}")
    @ResponseBodyType(InvoiceBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("invoiceId") String invoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = GetInvoiceRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setInvoiceId(invoiceId)
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetInvoice", observer -> client.getInvoice(request, authorization, observer),
            HttpStatus.OK, READ_MESSAGE, InvoiceRestMapper::toDetail);
    }

    /**
     * Edit of a <b>draft</b> (also to issue it): the creation body plus {@code version}; it requires
     * {@code INVOICES_CREATE}. 409 if the version is not the current one or if it is already issued: an issued invoice is
     * immutable.
     */
    @PutMapping("/{invoiceId}")
    @ResponseBodyType(InvoiceBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("invoiceId") String invoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            var request = UpdateInvoiceRequest.newBuilder()
                .setInvoiceId(invoiceId)
                .setInvoice(invoiceInput(validator.companyId(companyId), json, validator, Set.of("version")))
                .setVersion(validator.requiredLong(json, "version"))
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("UpdateInvoice", observer -> client.updateInvoice(request, authorization, observer),
                HttpStatus.OK, UPDATED_MESSAGE, InvoiceRestMapper::toDetail);
        });
    }

    /**
     * Resends a rejected electronic invoice to the DGII, with another e-NCF; it requires {@code INVOICES_RESEND}. 409 if
     * it is not rejected.
     */
    @PostMapping("/{invoiceId}/electronic/resend")
    @ResponseBodyType(InvoiceBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> resend(@PathVariable("companyId") String companyId,
            @PathVariable("invoiceId") String invoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = ResendElectronicInvoiceRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId)).setInvoiceId(invoiceId).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ResendElectronicInvoice",
            observer -> client.resendElectronicInvoice(request, authorization, observer),
            HttpStatus.OK, "Invoice resent to the DGII", InvoiceRestMapper::toDetail);
    }

    /** An invoice's credit notes, from first to last; it requires {@code INVOICES_READ}. */
    @GetMapping("/{invoiceId}/credit-notes")
    @ResponseBodyType(value = CreditNoteBody.class, in = List.class)
    public Mono<ResponseEntity<ApiResponse<?>>> creditNotes(@PathVariable("companyId") String companyId,
            @PathVariable("invoiceId") String invoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = ListCreditNotesRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId)).setInvoiceId(invoiceId).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListCreditNotes", observer -> client.listCreditNotes(request, authorization, observer),
            HttpStatus.OK, "Credit notes retrieved", InvoiceRestMapper::creditNotes);
    }

    /**
     * Issues a credit note ({@code invoiceVersion}, {@code reason}, {@code restock}, {@code lines[] {line, quantity}} and, if
     * money has to be refunded, {@code refundMethod}, {@code refundAccount} and {@code refundReference}); it requires
     * {@code INVOICES_CANCEL} and {@code Idempotency-Key}. 409 if the invoice changed.
     */
    @PostMapping("/{invoiceId}/credit-notes")
    @ResponseBodyType(CreditNoteBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> createCreditNote(@PathVariable("companyId") String companyId,
            @PathVariable("invoiceId") String invoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = RequestValidator.IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, CREDIT_NOTE_PROPERTIES);
            String reason = validator.requiredText(json, "reason");
            var builder = CreateCreditNoteRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setInvoiceId(invoiceId)
                .setInvoiceVersion(validator.requiredLong(json, "invoiceVersion"))
                .setReason(reason == null ? "" : reason)
                .setRestock(validator.requiredBoolean(json, "restock"))
                .setRefundMethod(validator.enumParam("refundMethod", validator.optionalText(json, "refundMethod"),
                    ReceivableRestMapper::parseMethod, PaymentMethod.PAYMENT_METHOD_UNSPECIFIED,
                    ReceivableRestMapper.METHODS))
                .setRefundAccountId(validator.optionalUuid(json, "refundAccount"))
                .setRefundReference(validator.optionalText(json, "refundReference"));
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                validator.add(RequestValidator.IDEMPOTENCY_KEY + ": required");
            } else {
                builder.setIdempotencyKey(validator.requireUuid(RequestValidator.IDEMPOTENCY_KEY,
                    idempotencyKey.strip()));
            }
            var lines = validator.objectList(json, "lines", InvoiceRequestMapper.MAX_LINES);
            for (int i = 0; i < lines.size(); i++) {
                var line = lines.get(i);
                if (line == null) continue;
                var lineValidator = validator.atPath("lines[" + i + "]");
                lineValidator.onlyAllowed(line, CREDIT_NOTE_LINE_PROPERTIES);
                builder.addLines(CreditNoteLineInput.newBuilder()
                    .setLine((int) Math.clamp(lineValidator.requiredLong(line, "line"), -1,
                        InvoiceRequestMapper.MAX_LINES))
                    .setQuantity(lineValidator.optionalText(line, "quantity"))
                    .addAllSerials(lineValidator.parseSerials(line)));
            }
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("CreateCreditNote",
                observer -> client.createCreditNote(builder.build(), authorization, observer),
                HttpStatus.CREATED, "Credit note issued", InvoiceRestMapper::creditNote);
        });
    }

    /** Resends a rejected credit note to the DGII, with another e-NCF; it requires {@code INVOICES_RESEND}. */
    @PostMapping("/credit-notes/{creditNoteId}/electronic/resend")
    @ResponseBodyType(CreditNoteBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> resendCreditNote(@PathVariable("companyId") String companyId,
            @PathVariable("creditNoteId") String creditNoteId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = ResendCreditNoteRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId)).setCreditNoteId(creditNoteId).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ResendCreditNote", observer -> client.resendCreditNote(request, authorization, observer),
            HttpStatus.OK, "Credit note resent to the DGII", InvoiceRestMapper::creditNote);
    }

    /** Body common to creation and editing. */
    private static InvoiceInput invoiceInput(long companyId, Map<String, Object> json, RequestValidator validator,
            Set<String> extra) {
        var allowed = new HashSet<>(PROPERTIES);
        allowed.addAll(extra);
        validator.onlyAllowed(json, allowed);

        String customerId = validator.requiredText(json, "customerId");
        String issueDate = validator.requiredText(json, "issueDate");
        var builder = InvoiceInput.newBuilder()
            .setCompanyId(companyId)
            .setCustomerId(customerId == null ? "" : customerId)
            .setReceiptType(validator.requiredEnum(json, "receiptType", InvoiceRestMapper::parseReceiptType,
                InvoiceReceiptType.INVOICE_RECEIPT_TYPE_UNSPECIFIED, InvoiceRestMapper.RECEIPT_TYPES))
            .setPaymentCondition(validator.requiredEnum(json, "paymentCondition",
                InvoiceRestMapper::parsePaymentCondition, InvoicePaymentCondition.INVOICE_PAYMENT_CONDITION_UNSPECIFIED,
                InvoiceRestMapper.PAYMENT_CONDITIONS))
            .setIssueDate(issueDate == null ? "" : issueDate)
            .setDueDate(validator.optionalText(json, "dueDate"))
            .setNotes(validator.optionalText(json, "notes"))
            .setPaymentMethod(validator.enumParam("paymentMethod", validator.optionalText(json, "paymentMethod"),
                ReceivableRestMapper::parseMethod, PaymentMethod.PAYMENT_METHOD_UNSPECIFIED,
                ReceivableRestMapper.METHODS))
            .setPaymentAccountId(validator.optionalUuid(json, "paymentAccount"))
            .setPaymentReference(validator.optionalText(json, "paymentReference"))
            .setStatus(validator.requiredEnum(json, "status", InvoiceRestMapper::parseStatus,
                InvoiceStatus.INVOICE_STATUS_UNSPECIFIED, InvoiceRestMapper.STATUSES))
            .setWarehouseId(validator.optionalUuid(json, "warehouseId"))
            .setIncomeType(InvoiceRequestMapper.incomeType(validator, json));
        var taxes = validator.optionalObject(json, "taxes");
        if (taxes != null) {
            var taxesValidator = validator.atPath("taxes");
            taxesValidator.onlyAllowed(taxes, TAX_PROPERTIES);
            builder.setTaxes(SaleTaxes.newBuilder()
                .setSelectiveTax(taxesValidator.optionalText(taxes, "selectiveTax"))
                .setOtherTaxes(taxesValidator.optionalText(taxes, "otherTaxes"))
                .setLegalTip(taxesValidator.optionalText(taxes, "legalTip")));
        }
        return builder.addAllLines(InvoiceRequestMapper.invoiceLineInputs(json, validator)).build();
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
