package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.purchasing.v1.AddedTaxes;
import com.sanigest.contract.purchasing.v1.AssetCategory;
import com.sanigest.contract.purchasing.v1.CostType;
import com.sanigest.contract.purchasing.v1.CreatePurchaseRequest;
import com.sanigest.contract.purchasing.v1.ExpenseCategory;
import com.sanigest.contract.purchasing.v1.ExpenseInput;
import com.sanigest.contract.purchasing.v1.GetPurchaseRequest;
import com.sanigest.contract.purchasing.v1.ListPurchasesRequest;
import com.sanigest.contract.purchasing.v1.ListReceptionsRequest;
import com.sanigest.contract.purchasing.v1.ListSupplierNotesRequest;
import com.sanigest.contract.purchasing.v1.PaymentCondition;
import com.sanigest.contract.purchasing.v1.PurchaseInput;
import com.sanigest.contract.purchasing.v1.PurchaseLineInput;
import com.sanigest.contract.purchasing.v1.PurchaseListStatus;
import com.sanigest.contract.purchasing.v1.PurchaseSort;
import com.sanigest.contract.purchasing.v1.PurchaseStatus;
import com.sanigest.contract.purchasing.v1.PurchaseTaxes;
import com.sanigest.contract.purchasing.v1.PurchaseType;
import com.sanigest.contract.purchasing.v1.ReceiptType;
import com.sanigest.contract.purchasing.v1.ReceptionLineInput;
import com.sanigest.contract.purchasing.v1.ReceptionStatus;
import com.sanigest.contract.purchasing.v1.RegisterReceptionRequest;
import com.sanigest.contract.purchasing.v1.RegisterSupplierNoteRequest;
import com.sanigest.contract.purchasing.v1.SupplierNoteKind;
import com.sanigest.contract.purchasing.v1.SupplierPaymentMethod;
import com.sanigest.contract.purchasing.v1.UpdatePurchaseRequest;
import com.sanigest.gateway.dtos.PurchaseBody;
import com.sanigest.gateway.dtos.PurchasePageBody;
import com.sanigest.gateway.dtos.PurchaseReceptionsBody;
import com.sanigest.gateway.dtos.RegisteredReceptionBody;
import com.sanigest.gateway.dtos.SupplierNoteBody;
import com.sanigest.gateway.dtos.SupplierNotesBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.PayableRestMapper;
import com.sanigest.gateway.mappers.PurchaseRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.purchasing.PurchaseServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.ArrayList;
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
 * A company's purchases, expenses and assets. It neither authenticates nor authorizes: it forwards the
 * {@code Authorization} header to Purchasing Service, which validates the JWT and requires the permission of each
 * operation's type (purchases and assets {@code PURCHASES_*}, expenses {@code EXPENSES_*}). Only the form is validated
 * here: JSON types, required fields, enum values and allowed properties <b>according to the type</b>. The service
 * validates dates, decimals, ranges, NCF and rules between fields. See docs/purchase-api.md.
 * <p>
 * Creation requires {@code Idempotency-Key} (UUID): after a 504 the client can repeat it with the same key and gets
 * the already created record. The edit is not retried: repeating it with the same version gets 409.
 */
@RestController
@RequestMapping("/companies/{companyId}/purchases")
public class PurchaseGatewayController {

    static final String CREATED_MESSAGE = "Operation saved";
    static final String LISTED_MESSAGE = "Purchases and expenses retrieved";
    static final String READ_MESSAGE = "Operation retrieved";
    static final String UPDATED_MESSAGE = "Operation updated";
    static final String RECEPTIONS_MESSAGE = "Receptions retrieved";
    static final String RECEIVED_MESSAGE = "Reception recorded";
    static final String NOTES_MESSAGE = "Supplier notes retrieved";
    static final String NOTED_MESSAGE = "Note recorded";
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final int MAX_QUERY_LENGTH = 100;
    /** One more than the service's maximum (200): the service reports the limit with its business message. */
    static final int MAX_LINES = 201;

    static final Set<String> COMMON_PROPERTIES = Set.of("type", "supplierId", "documentDate", "supplierInvoiceNumber",
        "receiptType", "ncf", "paymentCondition", "dueDate", "notes", "status", "paymentMethod", "paymentAccount",
        "paymentReference", "costType", "withholding", "taxes");
    static final Map<PurchaseType, Set<String>> TYPE_PROPERTIES = Map.of(
        PurchaseType.PURCHASE_TYPE_PURCHASE, Set.of("lines", "receptionStatus", "warehouse", "warehouseId"),
        PurchaseType.PURCHASE_TYPE_ASSET, Set.of("lines", "assetCategory", "servicesAmount"),
        PurchaseType.PURCHASE_TYPE_EXPENSE, Set.of("expense", "servicesAmount"));
    static final Set<String> LINE_AMOUNTS = Set.of("quantity", "unitCost", "discountPercent", "itbisRate");
    static final Set<String> RECEPTION_PROPERTIES = Set.of("receptionDate", "notes", "lines", "purchaseVersion",
        "warehouseId");
    static final Set<String> RECEPTION_LINE_PROPERTIES = Set.of("productId", "quantity", "lot", "expiresOn", "serials");
    static final Set<String> RETURNED_LINE_PROPERTIES = Set.of("productId", "quantity", "serials");
    static final Set<String> NOTE_PROPERTIES = Set.of("kind", "ncf", "noteDate", "reason", "goodsAmount",
        "servicesAmount", "itbis", "taxes", "returned", "paymentMethod", "paymentAccount", "paymentReference", "purchaseVersion",
        "warehouseId");
    static final Set<String> NOTE_TAX_PROPERTIES = Set.of("selectiveTax", "otherTaxes", "legalTip");
    static final Set<String> TAX_PROPERTIES = Set.of("selectiveTax", "otherTaxes", "legalTip", "itbisToCost",
        "itbisProportional");
    static final Set<String> EXPENSE_PROPERTIES = Set.of("category", "concept", "amount", "itbisRate");

    private final PurchaseServiceClient client;

    public PurchaseGatewayController(PurchaseServiceClient client) {
        this.client = client;
    }

    /**
     * Paginated list with {@code summary}; it requires {@code PURCHASES_READ} or {@code EXPENSES_READ} (with only
     * one, the types it allows are visible). Filters: {@code search}, {@code type}, {@code status} (PAID, PENDING,
     * PARTIAL, DRAFT), {@code from}/{@code to} (YYYY-MM-DD, inclusive), {@code sort} ({@code -documentDate} by
     * default or {@code documentDate}). Read without effects: safe to retry.
     */
    @GetMapping
    @Returns(PurchasePageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "search", required = false) String search,
            @RequestParam(value = "type", required = false) String type,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "sort", required = false) String sort) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        String text = search == null ? "" : search.strip();
        if (text.length() > MAX_QUERY_LENGTH) {
            shape.add("search: maxCharactersExceeded(max=" + MAX_QUERY_LENGTH + ")");
        }
        var request = ListPurchasesRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0))
            .setQuery(text)
            .setType(shape.enumParam("type", type, PurchaseRestMapper::parseType,
                PurchaseType.PURCHASE_TYPE_UNSPECIFIED, PurchaseRestMapper.TYPES))
            .setStatus(shape.enumParam("status", status, PurchaseRestMapper::parseListStatus,
                PurchaseListStatus.PURCHASE_LIST_STATUS_UNSPECIFIED, PurchaseRestMapper.LIST_STATUSES))
            .setFrom(from == null ? "" : from.strip())
            .setTo(to == null ? "" : to.strip())
            .setSort(shape.enumParam("sort", sort, PurchaseRestMapper::parseSort,
                PurchaseSort.PURCHASE_SORT_UNSPECIFIED, PurchaseRestMapper.SORTS))
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ListPurchases", observer -> client.listPurchases(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, PurchaseRestMapper::purchases);
    }

    /**
     * Creation as a draft ({@code status: DRAFT}) or a record ({@code REGISTERED}); it requires the type's creation
     * permission.
     * It answers 201 with the record, also when the key had already been used (it is the same record).
     */
    @PostMapping
    @Returns(PurchaseBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            String key = idempotencyKey(idempotencyKey, shape);
            var request = CreatePurchaseRequest.newBuilder()
                .setPurchase(purchaseInput(shape.companyId(companyId), json, shape, Set.of()))
                .setIdempotencyKey(key)
                .build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("CreatePurchase", observer -> client.createPurchase(request, authorization, observer),
                HttpStatus.CREATED, CREATED_MESSAGE, PurchaseRestMapper::detail);
        });
    }

    /**
     * Record; it requires the read permission of its type. A {@code purchaseId} that is not a UUID is 404, like any
     * record that does not exist in the company. Safe to retry.
     */
    @GetMapping("/{purchaseId}")
    @Returns(PurchaseBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("purchaseId") String purchaseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = GetPurchaseRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setPurchaseId(purchaseId)
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("GetPurchase", observer -> client.getPurchase(request, authorization, observer),
            HttpStatus.OK, READ_MESSAGE, PurchaseRestMapper::detail);
    }

    /**
     * Edit of a <b>draft</b>: the creation body plus {@code version}. It replaces everything editable, including the
     * type (it requires the edit permission of the current type and of the new one). 409 if the version is not the
     * current one or if it is already
     * registered: a registered one is immutable.
     */
    @PutMapping("/{purchaseId}")
    @Returns(PurchaseBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("purchaseId") String purchaseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            var request = UpdatePurchaseRequest.newBuilder()
                .setPurchaseId(purchaseId)
                .setPurchase(purchaseInput(shape.companyId(companyId), json, shape, Set.of("version")))
                .setVersion(shape.requiredLong(json, "version"))
                .build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("UpdatePurchase", observer -> client.updatePurchase(request, authorization, observer),
                HttpStatus.OK, UPDATED_MESSAGE, PurchaseRestMapper::detail);
        });
    }

    /**
     * Receipts of goods of a registered purchase and what is pending per product; it requires {@code PURCHASES_READ}.
     * 404 if it does not exist, or if it is a draft, an expense or an asset. Safe to retry.
     */
    @GetMapping("/{purchaseId}/receptions")
    @Returns(PurchaseReceptionsBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> receptions(@PathVariable("companyId") String companyId,
            @PathVariable("purchaseId") String purchaseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = ListReceptionsRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setPurchaseId(purchaseId)
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ListReceptions", observer -> client.listReceptions(request, authorization, observer),
            HttpStatus.OK, RECEPTIONS_MESSAGE, PurchaseRestMapper::receptions);
    }

    /**
     * Records what was received and adds it to the stock; it requires {@code PURCHASES_UPDATE}. It answers 201 also
     * when the key had already been used (it is the same receipt). 409 if it was already received in full or if
     * {@code purchaseVersion} is not the current one.
     */
    @PostMapping("/{purchaseId}/receptions")
    @Returns(RegisteredReceptionBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> registerReception(@PathVariable("companyId") String companyId,
            @PathVariable("purchaseId") String purchaseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            String key = idempotencyKey(idempotencyKey, shape);
            shape.onlyAllowed(json, RECEPTION_PROPERTIES);
            String receptionDate = shape.requiredText(json, "receptionDate");
            var builder = RegisterReceptionRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setPurchaseId(purchaseId)
                .setReceptionDate(receptionDate == null ? "" : receptionDate)
                .setNotes(shape.optionalText(json, "notes"))
                .setPurchaseVersion(shape.requiredLong(json, "purchaseVersion"))
                .setWarehouseId(shape.optionalUuid(json, "warehouseId"))
                .setIdempotencyKey(key);
            builder.addAllLines(quantities(json, "lines", shape, RECEPTION_LINE_PROPERTIES));
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            var request = builder.build();
            return unary("RegisterReception", observer -> client.registerReception(request, authorization, observer),
                HttpStatus.CREATED, RECEIVED_MESSAGE, PurchaseRestMapper::registeredReception);
        });
    }

    /**
     * The supplier's credit and debit notes and what can still be returned to them; it requires the type's read
     * permission. 404 as in the record. Safe to retry.
     */
    @GetMapping("/{purchaseId}/supplier-notes")
    @Returns(SupplierNotesBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> supplierNotes(@PathVariable("companyId") String companyId,
            @PathVariable("purchaseId") String purchaseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = ListSupplierNotesRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setPurchaseId(purchaseId)
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ListSupplierNotes", observer -> client.listSupplierNotes(request, authorization, observer),
            HttpStatus.OK, NOTES_MESSAGE, PurchaseRestMapper::notes);
    }

    /**
     * Records a supplier's note: it changes the balance and, if applicable, moves money and takes what was returned out of
     * stock. It requires the type's edit permission. It answers 201 also when the key had already been used (it is the same
     * note). 409 if {@code purchaseVersion} is not the current one.
     */
    @PostMapping("/{purchaseId}/supplier-notes")
    @Returns(SupplierNoteBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> registerSupplierNote(@PathVariable("companyId") String companyId,
            @PathVariable("purchaseId") String purchaseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            String key = idempotencyKey(idempotencyKey, shape);
            shape.onlyAllowed(json, NOTE_PROPERTIES);
            String ncf = shape.requiredText(json, "ncf");
            String noteDate = shape.requiredText(json, "noteDate");
            String reason = shape.requiredText(json, "reason");
            var request = RegisterSupplierNoteRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setPurchaseId(purchaseId)
                .setKind(requiredEnum(shape, json, "kind", PurchaseRestMapper::parseNoteKind,
                    SupplierNoteKind.SUPPLIER_NOTE_KIND_UNSPECIFIED, PurchaseRestMapper.NOTE_KINDS))
                .setNcf(ncf == null ? "" : ncf)
                .setNoteDate(noteDate == null ? "" : noteDate)
                .setReason(reason == null ? "" : reason)
                .setGoodsAmount(shape.optionalText(json, "goodsAmount"))
                .setServicesAmount(shape.optionalText(json, "servicesAmount"))
                .setItbis(shape.optionalText(json, "itbis"))
                .setTaxes(noteTaxes(json, shape))
                .addAllReturned(quantities(json, "returned", shape, RETURNED_LINE_PROPERTIES))
                .setPaymentMethod(shape.enumParam("paymentMethod", shape.optionalText(json, "paymentMethod"),
                    PayableRestMapper::parseMethod, SupplierPaymentMethod.SUPPLIER_PAYMENT_METHOD_UNSPECIFIED,
                    PayableRestMapper.METHODS))
                .setPaymentAccountId(shape.optionalUuid(json, "paymentAccount"))
                .setPaymentReference(shape.optionalText(json, "paymentReference"))
                .setPurchaseVersion(shape.requiredLong(json, "purchaseVersion"))
                .setWarehouseId(shape.optionalUuid(json, "warehouseId"))
                .setIdempotencyKey(key)
                .build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("RegisterSupplierNote", observer -> client.registerSupplierNote(request, authorization, observer),
                HttpStatus.CREATED, NOTED_MESSAGE, PurchaseRestMapper::note);
        });
    }

    private static AddedTaxes noteTaxes(Map<String, Object> json, RequestShape shape) {
        var taxes = shape.optionalObject(json, "taxes");
        if (taxes == null) return AddedTaxes.getDefaultInstance();
        var nested = shape.nested("taxes");
        nested.onlyAllowed(taxes, NOTE_TAX_PROPERTIES);
        return AddedTaxes.newBuilder()
            .setSelectiveTax(nested.optionalText(taxes, "selectiveTax"))
            .setOtherTaxes(nested.optionalText(taxes, "otherTaxes"))
            .setLegalTip(nested.optionalText(taxes, "legalTip"))
            .build();
    }

    /** Products with their quantity: what was received in a receipt of goods or returned with a note. */
    private static List<ReceptionLineInput> quantities(Map<String, Object> json, String field, RequestShape shape,
            Set<String> properties) {
        var result = new ArrayList<ReceptionLineInput>();
        var lines = shape.objectList(json, field, MAX_LINES);
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            if (line == null) continue;
            var lineShape = shape.nested(field + "[" + i + "]");
            lineShape.onlyAllowed(line, properties);
            result.add(ReceptionLineInput.newBuilder()
                .setProductId(lineShape.optionalText(line, "productId"))
                .setQuantity(lineShape.optionalText(line, "quantity"))
                .setLot(lineShape.optionalText(line, "lot"))
                .setExpiresOn(lineShape.optionalText(line, "expiresOn"))
                .addAllSerials(lineShape.serials(line))
                .build());
        }
        return result;
    }

    private static String idempotencyKey(String header, RequestShape shape) {
        if (header == null || header.isBlank()) {
            shape.add(IDEMPOTENCY_KEY + ": required");
            return "";
        }
        return shape.uuid(IDEMPOTENCY_KEY, header.strip());
    }

    /**
     * Body common to creation and editing. {@code type} decides which other properties are accepted; if it is
     * missing or not valid, those of all the types are accepted so as not to add errors that depend on it.
     */
    private static PurchaseInput purchaseInput(long companyId, Map<String, Object> json, RequestShape shape,
            Set<String> extra) {
        String typeText = shape.requiredText(json, "type");
        PurchaseType type = typeText == null ? PurchaseType.PURCHASE_TYPE_UNSPECIFIED
            : shape.enumParam("type", typeText, PurchaseRestMapper::parseType, PurchaseType.PURCHASE_TYPE_UNSPECIFIED,
                PurchaseRestMapper.TYPES);
        var allowed = new HashSet<>(COMMON_PROPERTIES);
        allowed.addAll(extra);
        if (TYPE_PROPERTIES.containsKey(type)) {
            allowed.addAll(TYPE_PROPERTIES.get(type));
        } else {
            TYPE_PROPERTIES.values().forEach(allowed::addAll);
        }
        shape.onlyAllowed(json, allowed);

        String supplierId = shape.requiredText(json, "supplierId");
        String documentDate = shape.requiredText(json, "documentDate");
        var builder = PurchaseInput.newBuilder()
            .setCompanyId(companyId)
            .setType(type)
            .setSupplierId(supplierId == null ? "" : supplierId)
            .setDocumentDate(documentDate == null ? "" : documentDate)
            .setSupplierInvoiceNumber(shape.optionalText(json, "supplierInvoiceNumber"))
            .setReceiptType(requiredEnum(shape, json, "receiptType", PurchaseRestMapper::parseReceiptType,
                ReceiptType.RECEIPT_TYPE_UNSPECIFIED, PurchaseRestMapper.RECEIPT_TYPES))
            .setNcf(shape.optionalText(json, "ncf"))
            .setPaymentCondition(requiredEnum(shape, json, "paymentCondition",
                PurchaseRestMapper::parsePaymentCondition, PaymentCondition.PAYMENT_CONDITION_UNSPECIFIED,
                PurchaseRestMapper.PAYMENT_CONDITIONS))
            .setDueDate(shape.optionalText(json, "dueDate"))
            .setNotes(shape.optionalText(json, "notes"))
            .setPaymentMethod(shape.enumParam("paymentMethod", shape.optionalText(json, "paymentMethod"),
                PayableRestMapper::parseMethod, SupplierPaymentMethod.SUPPLIER_PAYMENT_METHOD_UNSPECIFIED,
                PayableRestMapper.METHODS))
            .setPaymentAccountId(shape.optionalUuid(json, "paymentAccount"))
            .setPaymentReference(shape.optionalText(json, "paymentReference"))
            .setStatus(requiredEnum(shape, json, "status", PurchaseRestMapper::parseStatus,
                PurchaseStatus.PURCHASE_STATUS_UNSPECIFIED, PurchaseRestMapper.STATUSES))
            .setReceptionStatus(shape.enumParam("receptionStatus", shape.optionalText(json, "receptionStatus"),
                PurchaseRestMapper::parseReceptionStatus, ReceptionStatus.RECEPTION_STATUS_UNSPECIFIED,
                PurchaseRestMapper.RECEPTION_STATUSES))
            .setWarehouse(shape.optionalText(json, "warehouse"))
            .setWarehouseId(shape.optionalUuid(json, "warehouseId"))
            .setAssetCategory(shape.enumParam("assetCategory", shape.optionalText(json, "assetCategory"),
                PurchaseRestMapper::parseAssetCategory, AssetCategory.ASSET_CATEGORY_UNSPECIFIED,
                PurchaseRestMapper.ASSET_CATEGORIES))
            .setCostType(shape.enumParam("costType", shape.optionalText(json, "costType"),
                PurchaseRestMapper::parseCostType, CostType.COST_TYPE_UNSPECIFIED, PurchaseRestMapper.COST_TYPES))
            .setServicesAmount(shape.optionalText(json, "servicesAmount"));

        var lineProperties = new HashSet<>(LINE_AMOUNTS);
        if (type != PurchaseType.PURCHASE_TYPE_ASSET) lineProperties.add("productId");
        if (type != PurchaseType.PURCHASE_TYPE_PURCHASE) lineProperties.add("description");
        var lines = shape.objectList(json, "lines", MAX_LINES);
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            if (line == null) continue;
            var lineShape = shape.nested("lines[" + i + "]");
            lineShape.onlyAllowed(line, lineProperties);
            builder.addLines(PurchaseLineInput.newBuilder()
                .setProductId(lineShape.optionalText(line, "productId"))
                .setDescription(lineShape.optionalText(line, "description"))
                .setQuantity(lineShape.optionalText(line, "quantity"))
                .setUnitCost(lineShape.optionalText(line, "unitCost"))
                .setDiscountPercent(lineShape.optionalText(line, "discountPercent"))
                .setItbisRate(lineShape.optionalText(line, "itbisRate")));
        }

        var withholding = PayableRestMapper.withholding(shape, json);
        if (withholding != null) {
            builder.setWithholding(withholding);
        }

        var taxes = shape.optionalObject(json, "taxes");
        if (taxes != null) {
            var taxesShape = shape.nested("taxes");
            taxesShape.onlyAllowed(taxes, TAX_PROPERTIES);
            builder.setTaxes(PurchaseTaxes.newBuilder()
                .setSelectiveTax(taxesShape.optionalText(taxes, "selectiveTax"))
                .setOtherTaxes(taxesShape.optionalText(taxes, "otherTaxes"))
                .setLegalTip(taxesShape.optionalText(taxes, "legalTip"))
                .setItbisToCost(taxesShape.optionalText(taxes, "itbisToCost"))
                .setItbisProportional(taxesShape.optionalText(taxes, "itbisProportional")));
        }

        var expense = shape.optionalObject(json, "expense");
        if (expense != null) {
            var expenseShape = shape.nested("expense");
            expenseShape.onlyAllowed(expense, EXPENSE_PROPERTIES);
            builder.setExpense(ExpenseInput.newBuilder()
                .setCategory(expenseShape.enumParam("category", expenseShape.optionalText(expense, "category"),
                    PurchaseRestMapper::parseExpenseCategory, ExpenseCategory.EXPENSE_CATEGORY_UNSPECIFIED,
                    PurchaseRestMapper.EXPENSE_CATEGORIES))
                .setConcept(expenseShape.optionalText(expense, "concept"))
                .setAmount(expenseShape.optionalText(expense, "amount"))
                .setItbisRate(expenseShape.optionalText(expense, "itbisRate")));
        }
        return builder.build();
    }

    private static <E> E requiredEnum(RequestShape shape, Map<String, Object> json, String field,
            java.util.function.Function<String, E> parser, E unspecified, String allowed) {
        String text = shape.requiredText(json, field);
        return text == null ? unspecified : shape.enumParam(field, text, parser, unspecified, allowed);
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
