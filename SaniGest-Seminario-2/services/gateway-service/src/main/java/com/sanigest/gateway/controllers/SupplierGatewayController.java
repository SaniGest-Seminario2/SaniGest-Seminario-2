package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.purchasing.v1.CreateSupplierRequest;
import com.sanigest.contract.purchasing.v1.GetSupplierRequest;
import com.sanigest.contract.purchasing.v1.ImportSuppliersRequest;
import com.sanigest.contract.purchasing.v1.ImportSuppliersResponse;
import com.sanigest.contract.purchasing.v1.ListSuppliersRequest;
import com.sanigest.contract.purchasing.v1.SupplierCategory;
import com.sanigest.contract.purchasing.v1.SupplierPaymentTerm;
import com.sanigest.contract.purchasing.v1.SupplierSort;
import com.sanigest.contract.purchasing.v1.SupplierStatus;
import com.sanigest.contract.purchasing.v1.SupplyType;
import com.sanigest.contract.purchasing.v1.UpdateSupplierRequest;
import com.sanigest.errors.ImportRows;
import com.sanigest.gateway.dtos.ImportResultBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.SupplierRestMapper;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.purchasing.SupplierServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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
 * Proveedores de una empresa. No autentica ni autoriza: reenvía el header {@code Authorization} a Purchasing Service,
 * que valida el JWT y exige el permiso de cada operación en la empresa (Company Service). Aquí solo se
 * valida la forma: tipos, obligatorios, valores de enums y propiedades permitidas. Longitudes, formato de teléfono y
 * correo, dígito verificador del documento y la regla del plazo de crédito los valida el servicio.
 * <p>
 * No se reintenta: tras un 504 el proveedor pudo haberse registrado y un nuevo intento con el mismo documento recibirá
 * 409; repetir una edición con la misma versión, también.
 */
@RestController
@RequestMapping("/companies/{companyId}/suppliers")
public class SupplierGatewayController {

    static final String CREATED_MESSAGE = "Proveedor registrado correctamente";
    static final String LISTED_MESSAGE = "Proveedores obtenidos";
    static final String READ_MESSAGE = "Proveedor obtenido";
    static final String UPDATED_MESSAGE = "Proveedor actualizado correctamente";
    static final String CHECKED_MESSAGE = "Archivo comprobado";
    static final String IMPORTED_MESSAGE = "Importación completada";
    static final int MAX_QUERY_LENGTH = 100;
    static final Set<String> CREATE_PROPERTIES = Set.of("name", "taxId", "contactName", "phone", "email", "address",
        "supplyType", "category", "paymentTerm", "creditTermDays", "status", "notes");
    static final Set<String> UPDATE_PROPERTIES = Stream.concat(CREATE_PROPERTIES.stream(), Stream.of("version"))
        .collect(Collectors.toUnmodifiableSet());

    private final SupplierServiceClient client;

    public SupplierGatewayController(SupplierServiceClient client) {
        this.client = client;
    }

    /**
     * Listado paginado; exige {@code SUPPLIERS_READ} (lo verifica Purchasing Service). {@code q} busca en nombre,
     * contacto, teléfono, documento (sin guiones) y categoría; {@code status} filtra por estado; {@code sort} admite
     * {@code name,asc} (por defecto) o {@code createdAt,desc}. Lectura sin efectos: segura de reintentar.
     */
    @GetMapping
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "q", required = false) String q,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "sort", required = false) String sort) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        String text = q == null ? "" : q.strip();
        if (text.length() > MAX_QUERY_LENGTH) {
            shape.add("q: No debe superar " + MAX_QUERY_LENGTH + " caracteres");
        }
        var request = ListSuppliersRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0))
            .setQuery(text)
            .setStatus(shape.enumParam("status", status, SupplierRestMapper::parseStatus,
                SupplierStatus.SUPPLIER_STATUS_UNSPECIFIED, SupplierRestMapper.STATUSES))
            .setSort(shape.enumParam("sort", sort, SupplierRestMapper::parseSort,
                SupplierSort.SUPPLIER_SORT_UNSPECIFIED, SupplierRestMapper.SORTS))
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ListSuppliers", observer -> client.listSuppliers(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, SupplierRestMapper::suppliers);
    }

    /**
     * Cuerpo: {@code name} obligatorio. Por defecto: {@code supplyType=BOTH}, {@code paymentTerm=CASH},
     * {@code status=ACTIVE}, sin categoría. {@code creditTermDays} (15, 30, 60 o 90) es obligatorio con {@code CREDIT}
     * o {@code BOTH} y no se admite con {@code CASH}.
     */
    @PostMapping
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            long id = shape.companyId(companyId);
            var request = supplierRequest(id, json, shape);
            shape.onlyAllowed(json, CREATE_PROPERTIES);
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("CreateSupplier", observer -> client.createSupplier(request, authorization, observer),
                HttpStatus.CREATED, CREATED_MESSAGE, SupplierRestMapper::supplier);
        });
    }

    /**
     * Importa un lote (Excel leído en el navegador): {@code rows}, entre 1 y 100 con el cuerpo del alta. Todo o
     * nada; omite los que ya existen, así que repetirla no duplica. Con {@code validateOnly} solo comprueba. Exige
     * {@code SUPPLIERS_CREATE}.
     */
    @PostMapping("/import")
    public Mono<ResponseEntity<ApiResponse<?>>> importRows(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            long id = shape.companyId(companyId);
            var request = ImportSuppliersRequest.newBuilder()
                .setCompanyId(id)
                .setValidateOnly(shape.optionalBoolean(json, "validateOnly"))
                .addAllRows(shape.importRows(json, ImportRows.MAX, CREATE_PROPERTIES,
                    (row, rowShape) -> supplierRequest(id, row, rowShape)))
                .build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("ImportSuppliers", observer -> client.importSuppliers(request, authorization, observer),
                HttpStatus.OK, request.getValidateOnly() ? CHECKED_MESSAGE : IMPORTED_MESSAGE,
                (ImportSuppliersResponse r) -> new ImportResultBody(r.getNewCount(), r.getExistingRowsList()));
        });
    }

    /**
     * Ficha; exige {@code SUPPLIERS_READ}. Un {@code supplierId} que no es un UUID es 404, como cualquier proveedor que
     * no existe en la empresa (lo decide el servicio, después de validar al usuario). Segura de reintentar.
     */
    @GetMapping("/{supplierId}")
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("supplierId") String supplierId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = GetSupplierRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setSupplierId(supplierId)
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("GetSupplier", observer -> client.getSupplier(request, authorization, observer),
            HttpStatus.OK, READ_MESSAGE, SupplierRestMapper::detail);
    }

    /**
     * Cuerpo: el del alta más {@code version} (obligatoria, la de la última ficha leída); exige {@code SUPPLIERS_UPDATE}.
     * Reemplaza todos los campos editables: un opcional que no se envía queda vacío y un enum, con su valor por defecto.
     * 409 si la versión no es la vigente o si el documento es de otro proveedor de la empresa.
     */
    @PutMapping("/{supplierId}")
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("supplierId") String supplierId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            var request = UpdateSupplierRequest.newBuilder()
                .setSupplierId(supplierId)
                .setSupplier(supplierRequest(shape.companyId(companyId), json, shape))
                .setVersion(shape.requiredLong(json, "version"))
                .build();
            shape.onlyAllowed(json, UPDATE_PROPERTIES);
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("UpdateSupplier", observer -> client.updateSupplier(request, authorization, observer),
                HttpStatus.OK, UPDATED_MESSAGE, SupplierRestMapper::detail);
        });
    }

    /** Campos comunes del alta y la edición; los problemas de forma se acumulan en {@code shape}. */
    private static CreateSupplierRequest supplierRequest(long companyId, Map<String, Object> json, RequestShape shape) {
        String name = shape.requiredText(json, "name");
        return CreateSupplierRequest.newBuilder()
            .setCompanyId(companyId)
            .setName(name == null ? "" : name)
            .setTaxId(shape.optionalText(json, "taxId"))
            .setContactName(shape.optionalText(json, "contactName"))
            .setPhone(shape.optionalText(json, "phone"))
            .setEmail(shape.optionalText(json, "email"))
            .setAddress(shape.optionalText(json, "address"))
            .setSupplyType(shape.enumParam("supplyType", shape.optionalText(json, "supplyType"),
                SupplierRestMapper::parseSupplyType, SupplyType.SUPPLY_TYPE_UNSPECIFIED,
                SupplierRestMapper.SUPPLY_TYPES))
            .setCategory(shape.enumParam("category", shape.optionalText(json, "category"),
                SupplierRestMapper::parseCategory, SupplierCategory.SUPPLIER_CATEGORY_UNSPECIFIED,
                SupplierRestMapper.CATEGORIES))
            .setPaymentTerm(shape.enumParam("paymentTerm", shape.optionalText(json, "paymentTerm"),
                SupplierRestMapper::parsePaymentTerm, SupplierPaymentTerm.SUPPLIER_PAYMENT_TERM_UNSPECIFIED,
                SupplierRestMapper.PAYMENT_TERMS))
            .setCreditTermDays(shape.optionalInt(json, "creditTermDays"))
            .setStatus(shape.enumParam("status", shape.optionalText(json, "status"),
                SupplierRestMapper::parseStatus, SupplierStatus.SUPPLIER_STATUS_UNSPECIFIED,
                SupplierRestMapper.STATUSES))
            .setNotes(shape.optionalText(json, "notes"))
            .build();
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Tipo de contenido no soportado",
            "Content-Type: Debe ser application/json");
    }
}
