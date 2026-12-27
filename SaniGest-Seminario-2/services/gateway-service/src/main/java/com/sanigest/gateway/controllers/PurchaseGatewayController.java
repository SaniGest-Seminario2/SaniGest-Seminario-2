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
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.PayableRestMapper;
import com.sanigest.gateway.mappers.PurchaseRestMapper;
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
 * Compras, gastos y activos de una empresa. No autentica ni autoriza: reenvía el header {@code Authorization} a
 * Purchasing Service, que valida el JWT y exige el permiso del tipo de cada operación (compras y activos
 * {@code PURCHASES_*}, gastos {@code EXPENSES_*}). Aquí solo se valida la forma: tipos JSON, obligatorios, valores de
 * enums y propiedades permitidas <b>según el tipo</b>. Fechas, decimales, rangos, NCF y reglas entre campos los valida
 * el servicio. Ver docs/purchase-api.md.
 * <p>
 * El alta exige {@code Idempotency-Key} (UUID): tras un 504 el cliente puede repetirla con la misma clave y recibe el
 * registro ya creado. La edición no se reintenta: repetirla con la misma versión recibe 409.
 */
@RestController
@RequestMapping("/companies/{companyId}/purchases")
public class PurchaseGatewayController {

    static final String CREATED_MESSAGE = "Operación guardada correctamente";
    static final String LISTED_MESSAGE = "Compras y gastos obtenidos";
    static final String READ_MESSAGE = "Operación obtenida";
    static final String UPDATED_MESSAGE = "Operación actualizada correctamente";
    static final String RECEPTIONS_MESSAGE = "Recepciones obtenidas";
    static final String RECEIVED_MESSAGE = "Recepción registrada correctamente";
    static final String NOTES_MESSAGE = "Notas del proveedor obtenidas";
    static final String NOTED_MESSAGE = "Nota registrada correctamente";
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final int MAX_QUERY_LENGTH = 100;
    /** Una más que el máximo del servicio (200): el servicio informa el límite con su mensaje de negocio. */
    static final int MAX_LINES = 201;

    static final Set<String> COMMON_PROPERTIES = Set.of("type", "supplierId", "documentDate", "supplierInvoiceNumber",
        "receiptType", "ncf", "paymentCondition", "dueDate", "notes", "status", "paymentMethod", "paymentAccount",
        "paymentReference", "costType", "withholding", "taxes");
    static final Map<PurchaseType, Set<String>> TYPE_PROPERTIES = Map.of(
        PurchaseType.PURCHASE_TYPE_PURCHASE, Set.of("lines", "receptionStatus", "warehouse"),
        PurchaseType.PURCHASE_TYPE_ASSET, Set.of("lines", "assetCategory", "servicesAmount"),
        PurchaseType.PURCHASE_TYPE_EXPENSE, Set.of("expense", "servicesAmount"));
    static final Set<String> LINE_AMOUNTS = Set.of("quantity", "unitCost", "discountPercent", "itbisRate");
    static final Set<String> RECEPTION_PROPERTIES = Set.of("receptionDate", "notes", "lines", "purchaseVersion");
    static final Set<String> RECEPTION_LINE_PROPERTIES = Set.of("productId", "quantity");
    static final Set<String> NOTE_PROPERTIES = Set.of("kind", "ncf", "noteDate", "reason", "goodsAmount",
        "servicesAmount", "itbis", "taxes", "returned", "paymentMethod", "paymentAccount", "paymentReference", "purchaseVersion");
    static final Set<String> NOTE_TAX_PROPERTIES = Set.of("selectiveTax", "otherTaxes", "legalTip");
    static final Set<String> TAX_PROPERTIES = Set.of("selectiveTax", "otherTaxes", "legalTip", "itbisToCost",
        "itbisProportional");
    static final Set<String> EXPENSE_PROPERTIES = Set.of("category", "concept", "amount", "itbisRate");

    private final PurchaseServiceClient client;

    public PurchaseGatewayController(PurchaseServiceClient client) {
        this.client = client;
    }

    /**
     * Listado paginado con {@code summary}; exige {@code PURCHASES_READ} o {@code EXPENSES_READ} (con uno solo se ven
     * los tipos que permite). Filtros: {@code search}, {@code type}, {@code status} (PAID, PENDING, PARTIAL, DRAFT),
     * {@code from}/{@code to} (AAAA-MM-DD, inclusive), {@code sort} ({@code -documentDate} por defecto o
     * {@code documentDate}). Lectura sin efectos: segura de reintentar.
     */
    @GetMapping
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
            shape.add("search: No debe superar " + MAX_QUERY_LENGTH + " caracteres");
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
     * Alta como borrador ({@code status: DRAFT}) o registro ({@code REGISTERED}); exige el permiso de creación del tipo.
     * Responde 201 con la ficha, también cuando la clave ya se había usado (es el mismo registro).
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
     * Ficha; exige el permiso de lectura de su tipo. Un {@code purchaseId} que no es un UUID es 404, como cualquier
     * registro que no existe en la empresa. Segura de reintentar.
     */
    @GetMapping("/{purchaseId}")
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
     * Edición de un <b>borrador</b>: el cuerpo del alta más {@code version}. Reemplaza todo lo editable, incluido el
     * tipo (exige el permiso de edición del tipo actual y del nuevo). 409 si la versión no es la vigente o si ya está
     * registrado: un registro es inmutable.
     */
    @PutMapping("/{purchaseId}")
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
     * Recepciones de una compra registrada y lo pendiente por producto; exige {@code PURCHASES_READ}. 404 si no existe,
     * si es un borrador, un gasto o un activo. Segura de reintentar.
     */
    @GetMapping("/{purchaseId}/receptions")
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
     * Registra lo recibido y lo suma a las existencias; exige {@code PURCHASES_UPDATE}. Responde 201 también cuando la
     * clave ya se había usado (es la misma recepción). 409 si ya se recibió completa o si {@code purchaseVersion} no es
     * la vigente.
     */
    @PostMapping("/{purchaseId}/receptions")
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
                .setIdempotencyKey(key);
            builder.addAllLines(quantities(json, "lines", shape));
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            var request = builder.build();
            return unary("RegisterReception", observer -> client.registerReception(request, authorization, observer),
                HttpStatus.CREATED, RECEIVED_MESSAGE, PurchaseRestMapper::registeredReception);
        });
    }

    /**
     * Notas de crédito y débito del proveedor y lo que aún se le puede devolver; exige el permiso de lectura del tipo. 404
     * como la ficha. Segura de reintentar.
     */
    @GetMapping("/{purchaseId}/supplier-notes")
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
     * Registra una nota del proveedor: cambia el saldo y, si aplica, mueve dinero y saca de existencias lo devuelto. Exige el
     * permiso de edición del tipo. Responde 201 también cuando la clave ya se había usado (es la misma nota). 409 si
     * {@code purchaseVersion} no es la vigente.
     */
    @PostMapping("/{purchaseId}/supplier-notes")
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
                .addAllReturned(quantities(json, "returned", shape))
                .setPaymentMethod(shape.enumParam("paymentMethod", shape.optionalText(json, "paymentMethod"),
                    PayableRestMapper::parseMethod, SupplierPaymentMethod.SUPPLIER_PAYMENT_METHOD_UNSPECIFIED,
                    PayableRestMapper.METHODS))
                .setPaymentAccountId(shape.optionalUuid(json, "paymentAccount"))
                .setPaymentReference(shape.optionalText(json, "paymentReference"))
                .setPurchaseVersion(shape.requiredLong(json, "purchaseVersion"))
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

    /** Productos con su cantidad: lo recibido en una recepción o lo devuelto con una nota. */
    private static List<ReceptionLineInput> quantities(Map<String, Object> json, String field, RequestShape shape) {
        var result = new ArrayList<ReceptionLineInput>();
        var lines = shape.objectList(json, field, MAX_LINES);
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            if (line == null) continue;
            var lineShape = shape.nested(field + "[" + i + "]");
            lineShape.onlyAllowed(line, RECEPTION_LINE_PROPERTIES);
            result.add(ReceptionLineInput.newBuilder()
                .setProductId(lineShape.optionalText(line, "productId"))
                .setQuantity(lineShape.optionalText(line, "quantity"))
                .build());
        }
        return result;
    }

    private static String idempotencyKey(String header, RequestShape shape) {
        if (header == null || header.isBlank()) {
            shape.add(IDEMPOTENCY_KEY + ": Es obligatorio");
            return "";
        }
        return shape.uuid(IDEMPOTENCY_KEY, header.strip());
    }

    /**
     * Cuerpo común del alta y la edición. {@code type} decide qué otras propiedades se admiten; si falta o no es
     * válido, se admiten las de todos los tipos para no sumar errores que dependen de él.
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
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Tipo de contenido no soportado",
            "Content-Type: Debe ser application/json");
    }
}
