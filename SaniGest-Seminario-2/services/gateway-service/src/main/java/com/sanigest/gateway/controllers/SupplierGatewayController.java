package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.purchasing.v1.CreateSupplierRequest;
import com.sanigest.contract.purchasing.v1.SupplierCategory;
import com.sanigest.contract.purchasing.v1.SupplierPaymentTerm;
import com.sanigest.contract.purchasing.v1.SupplierStatus;
import com.sanigest.contract.purchasing.v1.SupplyType;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.SupplierRestMapper;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.purchasing.SupplierServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.UnsupportedMediaTypeStatusException;

import reactor.core.publisher.Mono;

/**
 * Proveedores de una empresa. No autentica ni autoriza: reenvía el header {@code Authorization} a Purchasing Service,
 * que valida el JWT, resuelve al actor y exige {@code SUPPLIERS_CREATE} en la empresa (Company Service). Aquí solo se
 * valida la forma: tipos, obligatorios, valores de enums y propiedades permitidas. Longitudes, formato de teléfono y
 * correo, dígito verificador del documento y la regla del plazo de crédito los valida el servicio.
 * <p>
 * No se reintenta: tras un 504 el proveedor pudo haberse registrado y un nuevo intento con el mismo documento recibirá
 * 409.
 */
@RestController
@RequestMapping("/companies/{companyId}/suppliers")
public class SupplierGatewayController {

    static final String CREATED_MESSAGE = "Proveedor registrado correctamente";
    static final Set<String> CREATE_PROPERTIES = Set.of("name", "taxId", "contactName", "phone", "email", "address",
        "supplyType", "category", "paymentTerm", "creditTermDays", "status", "notes");

    private final SupplierServiceClient client;

    public SupplierGatewayController(SupplierServiceClient client) {
        this.client = client;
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
            String name = shape.requiredText(json, "name");
            var request = CreateSupplierRequest.newBuilder()
                .setCompanyId(id)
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
            shape.onlyAllowed(json, CREATE_PROPERTIES);
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("CreateSupplier", observer -> client.createSupplier(request, authorization, observer),
                HttpStatus.CREATED, CREATED_MESSAGE, SupplierRestMapper::supplier);
        });
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Tipo de contenido no soportado",
            "Content-Type: Debe ser application/json");
    }
}
