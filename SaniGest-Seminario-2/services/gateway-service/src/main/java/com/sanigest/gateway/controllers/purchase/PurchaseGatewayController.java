package com.sanigest.gateway.controllers.purchase;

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
import com.sanigest.gateway.dtos.purchase.PurchaseBody;
import com.sanigest.gateway.dtos.purchase.PurchasePageBody;
import com.sanigest.gateway.dtos.purchase.PurchaseReceptionsBody;
import com.sanigest.gateway.dtos.purchase.RegisteredReceptionBody;
import com.sanigest.gateway.dtos.purchase.SupplierNoteBody;
import com.sanigest.gateway.dtos.purchase.SupplierNotesBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.payable.PayableRestMapper;
import com.sanigest.gateway.mappers.purchase.PurchaseRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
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
 * validates dates, decimals, ranges, NCF and rules between fields.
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
    @ResponseBodyType(PurchasePageBody.class)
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
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        String text = search == null ? "" : search.strip();
        if (text.length() > MAX_QUERY_LENGTH) {
            validator.add("search: maxCharactersExceeded(max=" + MAX_QUERY_LENGTH + ")");
        }
        var request = ListPurchasesRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .setQuery(text)
            .setType(validator.enumParam("type", type, PurchaseRestMapper::parseType,
                PurchaseType.PURCHASE_TYPE_UNSPECIFIED, PurchaseRestMapper.TYPES))
            .setStatus(validator.enumParam("status", status, PurchaseRestMapper::parseListStatus,
                PurchaseListStatus.PURCHASE_LIST_STATUS_UNSPECIFIED, PurchaseRestMapper.LIST_STATUSES))
            .setFrom(from == null ? "" : from.strip())
            .setTo(to == null ? "" : to.strip())
            .setSort(validator.enumParam("sort", sort, PurchaseRestMapper::parseSort,
                PurchaseSort.PURCHASE_SORT_UNSPECIFIED, PurchaseRestMapper.SORTS))
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListPurchases", observer -> client.listPurchases(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, PurchaseRestMapper::toPurchases);
    }

    /**
     * Creation as a draft ({@code status: DRAFT}) or a record ({@code REGISTERED}); it requires the type's creation
     * permission.
     * It answers 201 with the record, also when the key had already been used (it is the same record).
     */
    @PostMapping
    @ResponseBodyType(PurchaseBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            String key = idempotencyKey(idempotencyKey, validator);
            var request = CreatePurchaseRequest.newBuilder()
                .setPurchase(purchaseInput(validator.companyId(companyId), json, validator, Set.of()))
                .setIdempotencyKey(key)
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("CreatePurchase", observer -> client.createPurchase(request, authorization, observer),
                HttpStatus.CREATED, CREATED_MESSAGE, PurchaseRestMapper::toDetail);
        });
    }

    /**
     * Record; it requires the read permission of its type. A {@code purchaseId} that is not a UUID is 404, like any
     * record that does not exist in the company. Safe to retry.
     */
    @GetMapping("/{purchaseId}")
    @ResponseBodyType(PurchaseBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("purchaseId") String purchaseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = GetPurchaseRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setPurchaseId(purchaseId)
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetPurchase", observer -> client.getPurchase(request, authorization, observer),
            HttpStatus.OK, READ_MESSAGE, PurchaseRestMapper::toDetail);
    }

    /**
     * Edit of a <b>draft</b>: the creation body plus {@code version}. It replaces everything editable, including the
     * type (it requires the edit permission of the current type and of the new one). 409 if the version is not the
     * current one or if it is already
     * registered: a registered one is immutable.
     */
    @PutMapping("/{purchaseId}")
    @ResponseBodyType(PurchaseBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("purchaseId") String purchaseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            var request = UpdatePurchaseRequest.newBuilder()
                .setPurchaseId(purchaseId)
                .setPurchase(purchaseInput(validator.companyId(companyId), json, validator, Set.of("version")))
                .setVersion(validator.requiredLong(json, "version"))
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("UpdatePurchase", observer -> client.updatePurchase(request, authorization, observer),
                HttpStatus.OK, UPDATED_MESSAGE, PurchaseRestMapper::toDetail);
        });
    }

    /**
     * Receipts of goods of a registered purchase and what is pending per product; it requires {@code PURCHASES_READ}.
     * 404 if it does not exist, or if it is a draft, an expense or an asset. Safe to retry.
     */
    @GetMapping("/{purchaseId}/receptions")
    @ResponseBodyType(PurchaseReceptionsBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> getReceptions(@PathVariable("companyId") String companyId,
            @PathVariable("purchaseId") String purchaseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = ListReceptionsRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setPurchaseId(purchaseId)
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListReceptions", observer -> client.listReceptions(request, authorization, observer),
            HttpStatus.OK, RECEPTIONS_MESSAGE, PurchaseRestMapper::toReceptions);
    }

    /**
     * Records what was received and adds it to the stock; it requires {@code PURCHASES_UPDATE}. It answers 201 also
     * when the key had already been used (it is the same receipt). 409 if it was already received in full or if
     * {@code purchaseVersion} is not the current one.
     */
    @PostMapping("/{purchaseId}/receptions")
    @ResponseBodyType(RegisteredReceptionBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> registerReception(@PathVariable("companyId") String companyId,
            @PathVariable("purchaseId") String purchaseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            String key = idempotencyKey(idempotencyKey, validator);
            validator.onlyAllowed(json, RECEPTION_PROPERTIES);
            String receptionDate = validator.requiredText(json, "receptionDate");
            var builder = RegisterReceptionRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setPurchaseId(purchaseId)
                .setReceptionDate(receptionDate == null ? "" : receptionDate)
                .setNotes(validator.optionalText(json, "notes"))
                .setPurchaseVersion(validator.requiredLong(json, "purchaseVersion"))
                .setWarehouseId(validator.optionalUuid(json, "warehouseId"))
                .setIdempotencyKey(key);
            builder.addAllLines(parseQuantities(json, "lines", validator, RECEPTION_LINE_PROPERTIES));
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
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
    @ResponseBodyType(SupplierNotesBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> supplierNotes(@PathVariable("companyId") String companyId,
            @PathVariable("purchaseId") String purchaseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = ListSupplierNotesRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setPurchaseId(purchaseId)
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListSupplierNotes", observer -> client.listSupplierNotes(request, authorization, observer),
            HttpStatus.OK, NOTES_MESSAGE, PurchaseRestMapper::toNotes);
    }

    /**
     * Records a supplier's note: it changes the balance and, if applicable, moves money and takes what was returned out of
     * stock. It requires the type's edit permission. It answers 201 also when the key had already been used (it is the same
     * note). 409 if {@code purchaseVersion} is not the current one.
     */
    @PostMapping("/{purchaseId}/supplier-notes")
    @ResponseBodyType(SupplierNoteBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> registerSupplierNote(@PathVariable("companyId") String companyId,
            @PathVariable("purchaseId") String purchaseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            String key = idempotencyKey(idempotencyKey, validator);
            validator.onlyAllowed(json, NOTE_PROPERTIES);
            String ncf = validator.requiredText(json, "ncf");
            String noteDate = validator.requiredText(json, "noteDate");
            String reason = validator.requiredText(json, "reason");
            var request = RegisterSupplierNoteRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setPurchaseId(purchaseId)
                .setKind(requiredEnum(validator, json, "kind", PurchaseRestMapper::parseNoteKind,
                    SupplierNoteKind.SUPPLIER_NOTE_KIND_UNSPECIFIED, PurchaseRestMapper.NOTE_KINDS))
                .setNcf(ncf == null ? "" : ncf)
                .setNoteDate(noteDate == null ? "" : noteDate)
                .setReason(reason == null ? "" : reason)
                .setGoodsAmount(validator.optionalText(json, "goodsAmount"))
                .setServicesAmount(validator.optionalText(json, "servicesAmount"))
                .setItbis(validator.optionalText(json, "itbis"))
                .setTaxes(noteTaxes(json, validator))
                .addAllReturned(parseQuantities(json, "returned", validator, RETURNED_LINE_PROPERTIES))
                .setPaymentMethod(validator.enumParam("paymentMethod", validator.optionalText(json, "paymentMethod"),
                    PayableRestMapper::parseMethod, SupplierPaymentMethod.SUPPLIER_PAYMENT_METHOD_UNSPECIFIED,
                    PayableRestMapper.METHODS))
                .setPaymentAccountId(validator.optionalUuid(json, "paymentAccount"))
                .setPaymentReference(validator.optionalText(json, "paymentReference"))
                .setPurchaseVersion(validator.requiredLong(json, "purchaseVersion"))
                .setWarehouseId(validator.optionalUuid(json, "warehouseId"))
                .setIdempotencyKey(key)
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("RegisterSupplierNote", observer -> client.registerSupplierNote(request, authorization, observer),
                HttpStatus.CREATED, NOTED_MESSAGE, PurchaseRestMapper::toNote);
        });
    }

    private static AddedTaxes noteTaxes(Map<String, Object> json, RequestValidator validator) {
        var taxes = validator.optionalObject(json, "taxes");
        if (taxes == null) return AddedTaxes.getDefaultInstance();
        var nested = validator.atPath("taxes");
        nested.onlyAllowed(taxes, NOTE_TAX_PROPERTIES);
        return AddedTaxes.newBuilder()
            .setSelectiveTax(nested.optionalText(taxes, "selectiveTax"))
            .setOtherTaxes(nested.optionalText(taxes, "otherTaxes"))
            .setLegalTip(nested.optionalText(taxes, "legalTip"))
            .build();
    }

    /** Products with their quantity: what was received in a receipt of goods or returned with a note. */
    private static List<ReceptionLineInput> parseQuantities(Map<String, Object> json, String field,
        RequestValidator validator,
            Set<String> properties) {
        var result = new ArrayList<ReceptionLineInput>();
        var lines = validator.objectList(json, field, MAX_LINES);
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            if (line == null) continue;
            var lineValidator = validator.atPath(field + "[" + i + "]");
            lineValidator.onlyAllowed(line, properties);
            result.add(ReceptionLineInput.newBuilder()
                .setProductId(lineValidator.optionalText(line, "productId"))
                .setQuantity(lineValidator.optionalText(line, "quantity"))
                .setLot(lineValidator.optionalText(line, "lot"))
                .setExpiresOn(lineValidator.optionalText(line, "expiresOn"))
                .addAllSerials(lineValidator.parseSerials(line))
                .build());
        }
        return result;
    }

    private static String idempotencyKey(String header, RequestValidator validator) {
        if (header == null || header.isBlank()) {
            validator.add(IDEMPOTENCY_KEY + ": required");
            return "";
        }
        return validator.requireUuid(IDEMPOTENCY_KEY, header.strip());
    }

    /**
     * Body common to creation and editing. {@code type} decides which other properties are accepted; if it is
     * missing or not valid, those of all the types are accepted so as not to add errors that depend on it.
     */
    private static PurchaseInput purchaseInput(long companyId, Map<String, Object> json, RequestValidator validator,
            Set<String> extra) {
        String typeText = validator.requiredText(json, "type");
        PurchaseType type = typeText == null ? PurchaseType.PURCHASE_TYPE_UNSPECIFIED
            : validator.enumParam("type", typeText, PurchaseRestMapper::parseType,
                PurchaseType.PURCHASE_TYPE_UNSPECIFIED,
                PurchaseRestMapper.TYPES);
        var allowed = new HashSet<>(COMMON_PROPERTIES);
        allowed.addAll(extra);
        if (TYPE_PROPERTIES.containsKey(type)) {
            allowed.addAll(TYPE_PROPERTIES.get(type));
        } else {
            TYPE_PROPERTIES.values().forEach(allowed::addAll);
        }
        validator.onlyAllowed(json, allowed);

        String supplierId = validator.requiredText(json, "supplierId");
        String documentDate = validator.requiredText(json, "documentDate");
        var builder = PurchaseInput.newBuilder()
            .setCompanyId(companyId)
            .setType(type)
            .setSupplierId(supplierId == null ? "" : supplierId)
            .setDocumentDate(documentDate == null ? "" : documentDate)
            .setSupplierInvoiceNumber(validator.optionalText(json, "supplierInvoiceNumber"))
            .setReceiptType(requiredEnum(validator, json, "receiptType", PurchaseRestMapper::parseReceiptType,
                ReceiptType.RECEIPT_TYPE_UNSPECIFIED, PurchaseRestMapper.RECEIPT_TYPES))
            .setNcf(validator.optionalText(json, "ncf"))
            .setPaymentCondition(requiredEnum(validator, json, "paymentCondition",
                PurchaseRestMapper::parsePaymentCondition, PaymentCondition.PAYMENT_CONDITION_UNSPECIFIED,
                PurchaseRestMapper.PAYMENT_CONDITIONS))
            .setDueDate(validator.optionalText(json, "dueDate"))
            .setNotes(validator.optionalText(json, "notes"))
            .setPaymentMethod(validator.enumParam("paymentMethod", validator.optionalText(json, "paymentMethod"),
                PayableRestMapper::parseMethod, SupplierPaymentMethod.SUPPLIER_PAYMENT_METHOD_UNSPECIFIED,
                PayableRestMapper.METHODS))
            .setPaymentAccountId(validator.optionalUuid(json, "paymentAccount"))
            .setPaymentReference(validator.optionalText(json, "paymentReference"))
            .setStatus(requiredEnum(validator, json, "status", PurchaseRestMapper::parseStatus,
                PurchaseStatus.PURCHASE_STATUS_UNSPECIFIED, PurchaseRestMapper.STATUSES))
            .setReceptionStatus(validator.enumParam("receptionStatus", validator.optionalText(json, "receptionStatus"),
                PurchaseRestMapper::parseReceptionStatus, ReceptionStatus.RECEPTION_STATUS_UNSPECIFIED,
                PurchaseRestMapper.RECEPTION_STATUSES))
            .setWarehouse(validator.optionalText(json, "warehouse"))
            .setWarehouseId(validator.optionalUuid(json, "warehouseId"))
            .setAssetCategory(validator.enumParam("assetCategory", validator.optionalText(json, "assetCategory"),
                PurchaseRestMapper::parseAssetCategory, AssetCategory.ASSET_CATEGORY_UNSPECIFIED,
                PurchaseRestMapper.ASSET_CATEGORIES))
            .setCostType(validator.enumParam("costType", validator.optionalText(json, "costType"),
                PurchaseRestMapper::parseCostType, CostType.COST_TYPE_UNSPECIFIED, PurchaseRestMapper.COST_TYPES))
            .setServicesAmount(validator.optionalText(json, "servicesAmount"));

        var lineProperties = new HashSet<>(LINE_AMOUNTS);
        if (type != PurchaseType.PURCHASE_TYPE_ASSET) lineProperties.addAll(Set.of("productId", "unit"));
        if (type != PurchaseType.PURCHASE_TYPE_PURCHASE) lineProperties.add("description");
        var lines = validator.objectList(json, "lines", MAX_LINES);
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            if (line == null) continue;
            var lineValidator = validator.atPath("lines[" + i + "]");
            lineValidator.onlyAllowed(line, lineProperties);
            builder.addLines(PurchaseLineInput.newBuilder()
                .setProductId(lineValidator.optionalText(line, "productId"))
                .setDescription(lineValidator.optionalText(line, "description"))
                .setQuantity(lineValidator.optionalText(line, "quantity"))
                .setUnit(lineValidator.optionalText(line, "unit"))
                .setUnitCost(lineValidator.optionalText(line, "unitCost"))
                .setDiscountPercent(lineValidator.optionalText(line, "discountPercent"))
                .setItbisRate(lineValidator.optionalText(line, "itbisRate")));
        }

        var withholding = PayableRestMapper.parseWithholding(validator, json);
        if (withholding != null) {
            builder.setWithholding(withholding);
        }

        var taxes = validator.optionalObject(json, "taxes");
        if (taxes != null) {
            var taxesValidator = validator.atPath("taxes");
            taxesValidator.onlyAllowed(taxes, TAX_PROPERTIES);
            builder.setTaxes(PurchaseTaxes.newBuilder()
                .setSelectiveTax(taxesValidator.optionalText(taxes, "selectiveTax"))
                .setOtherTaxes(taxesValidator.optionalText(taxes, "otherTaxes"))
                .setLegalTip(taxesValidator.optionalText(taxes, "legalTip"))
                .setItbisToCost(taxesValidator.optionalText(taxes, "itbisToCost"))
                .setItbisProportional(taxesValidator.optionalText(taxes, "itbisProportional")));
        }

        var expense = validator.optionalObject(json, "expense");
        if (expense != null) {
            var expenseValidator = validator.atPath("expense");
            expenseValidator.onlyAllowed(expense, EXPENSE_PROPERTIES);
            builder.setExpense(ExpenseInput.newBuilder()
                .setCategory(expenseValidator.enumParam("category", expenseValidator.optionalText(expense, "category"),
                    PurchaseRestMapper::parseExpenseCategory, ExpenseCategory.EXPENSE_CATEGORY_UNSPECIFIED,
                    PurchaseRestMapper.EXPENSE_CATEGORIES))
                .setConcept(expenseValidator.optionalText(expense, "concept"))
                .setAmount(expenseValidator.optionalText(expense, "amount"))
                .setItbisRate(expenseValidator.optionalText(expense, "itbisRate")));
        }
        return builder.build();
    }

    private static <E> E requiredEnum(RequestValidator validator, Map<String, Object> json, String field,
            java.util.function.Function<String, E> parser, E unspecified, String allowed) {
        String text = validator.requiredText(json, field);
        return text == null ? unspecified : validator.enumParam(field, text, parser, unspecified, allowed);
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
