package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.customer.v1.CreateCustomerRequest;
import com.sanigest.contract.customer.v1.CustomerCategory;
import com.sanigest.contract.customer.v1.CustomerStatus;
import com.sanigest.contract.customer.v1.CustomerType;
import com.sanigest.contract.customer.v1.FiscalReceiptType;
import com.sanigest.contract.customer.v1.PaymentTerm;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.CustomerRestMapper;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.customer.CustomerServiceClient;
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
 * Clientes de una empresa. No autentica ni autoriza: reenvía el header {@code Authorization} a Customer Service, que
 * valida el JWT, resuelve al actor y exige {@code CUSTOMERS_CREATE} en la empresa (Company Service). Aquí solo se
 * valida la forma: tipos, obligatorios, valores de enums y propiedades permitidas. Longitudes, formato de teléfono y
 * correo, y el dígito verificador del documento los valida el servicio.
 * <p>
 * No se reintenta: tras un 504 el cliente pudo haberse registrado y un nuevo intento con el mismo documento recibirá
 * 409.
 */
@RestController
@RequestMapping("/companies/{companyId}/customers")
public class CustomerGatewayController {

    static final String CREATED_MESSAGE = "Cliente registrado correctamente";
    static final Set<String> CREATE_PROPERTIES = Set.of("customerType", "fullName", "taxId", "primaryPhone", "email",
        "secondaryPhone", "address", "province", "municipality", "country", "fiscalReceiptType", "paymentTerm",
        "category", "status", "notes");

    private final CustomerServiceClient client;

    public CustomerGatewayController(CustomerServiceClient client) {
        this.client = client;
    }

    /**
     * Cuerpo: {@code customerType} y {@code fullName} obligatorios. Por defecto: {@code fiscalReceiptType=FINAL_CONSUMER},
     * {@code paymentTerm=CASH}, {@code category=REGULAR}, {@code status=ACTIVE}, {@code country="República Dominicana"}.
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
            String typeName = shape.requiredText(json, "customerType");
            CustomerType type = typeName == null ? CustomerType.CUSTOMER_TYPE_UNSPECIFIED
                : shape.enumParam("customerType", typeName, CustomerRestMapper::parseCustomerType,
                    CustomerType.CUSTOMER_TYPE_UNSPECIFIED, CustomerRestMapper.CUSTOMER_TYPES);
            String fullName = shape.requiredText(json, "fullName");
            var request = CreateCustomerRequest.newBuilder()
                .setCompanyId(id)
                .setCustomerType(type)
                .setFullName(fullName == null ? "" : fullName)
                .setTaxId(shape.optionalText(json, "taxId"))
                .setPrimaryPhone(shape.optionalText(json, "primaryPhone"))
                .setEmail(shape.optionalText(json, "email"))
                .setSecondaryPhone(shape.optionalText(json, "secondaryPhone"))
                .setAddress(shape.optionalText(json, "address"))
                .setProvince(shape.optionalText(json, "province"))
                .setMunicipality(shape.optionalText(json, "municipality"))
                .setCountry(shape.optionalText(json, "country"))
                .setFiscalReceiptType(shape.enumParam("fiscalReceiptType", shape.optionalText(json, "fiscalReceiptType"),
                    CustomerRestMapper::parseFiscalReceiptType, FiscalReceiptType.FISCAL_RECEIPT_TYPE_UNSPECIFIED,
                    CustomerRestMapper.FISCAL_RECEIPT_TYPES))
                .setPaymentTerm(shape.enumParam("paymentTerm", shape.optionalText(json, "paymentTerm"),
                    CustomerRestMapper::parsePaymentTerm, PaymentTerm.PAYMENT_TERM_UNSPECIFIED,
                    CustomerRestMapper.PAYMENT_TERMS))
                .setCategory(shape.enumParam("category", shape.optionalText(json, "category"),
                    CustomerRestMapper::parseCategory, CustomerCategory.CUSTOMER_CATEGORY_UNSPECIFIED,
                    CustomerRestMapper.CATEGORIES))
                .setStatus(shape.enumParam("status", shape.optionalText(json, "status"),
                    CustomerRestMapper::parseStatus, CustomerStatus.CUSTOMER_STATUS_UNSPECIFIED,
                    CustomerRestMapper.STATUSES))
                .setNotes(shape.optionalText(json, "notes"))
                .build();
            shape.onlyAllowed(json, CREATE_PROPERTIES);
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("CreateCustomer", observer -> client.createCustomer(request, authorization, observer),
                HttpStatus.CREATED, CREATED_MESSAGE, CustomerRestMapper::customer);
        });
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Tipo de contenido no soportado",
            "Content-Type: Debe ser application/json");
    }
}
