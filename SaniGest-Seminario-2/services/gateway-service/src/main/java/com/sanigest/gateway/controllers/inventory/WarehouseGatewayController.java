package com.sanigest.gateway.controllers.inventory;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.catalog.v1.CreateWarehouseRequest;
import com.sanigest.contract.catalog.v1.ListWarehousesRequest;
import com.sanigest.contract.catalog.v1.UpdateWarehouseRequest;
import com.sanigest.gateway.dtos.inventory.WarehouseBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.inventory.InventoryRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.catalog.InventoryServiceClient;
import com.sanigest.http.response.ApiResponse;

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
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.UnsupportedMediaTypeStatusException;

import reactor.core.publisher.Mono;

/**
 * A company's warehouses. It only checks the form and forwards the Authorization header; permissions and rules are
 * verified by Catalog Service.
 */
@RestController
@RequestMapping("/companies/{companyId}/warehouses")
public class WarehouseGatewayController {

    static final String LISTED_MESSAGE = "Warehouses retrieved";
    static final String CREATED_MESSAGE = "Warehouse created";
    static final String UPDATED_MESSAGE = "Warehouse updated";
    static final Set<String> CREATE_PROPERTIES = Set.of("code", "name", "address");
    static final Set<String> UPDATE_PROPERTIES = Set.of("code", "name", "address", "active", "isDefault", "version");

    private final InventoryServiceClient client;

    public WarehouseGatewayController(InventoryServiceClient client) {
        this.client = client;
    }

    /** All of them, the default one first; it requires {@code INVENTORY_READ}. There is always one. Safe to retry. */
    @GetMapping
    @ResponseBodyType(value = WarehouseBody.class, in = List.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = ListWarehousesRequest.newBuilder().setCompanyId(validator.companyId(companyId)).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListWarehouses", observer -> client.listWarehouses(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, InventoryRestMapper::toWarehouses);
    }

    /** Active and not the default; it requires {@code INVENTORY_MANAGE}. 400 if the code or the name is already used. */
    @PostMapping
    @ResponseBodyType(WarehouseBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, CREATE_PROPERTIES);
            var request = CreateWarehouseRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setCode(orEmpty(validator.requiredText(json, "code")))
                .setName(orEmpty(validator.requiredText(json, "name")))
                .setAddress(validator.optionalText(json, "address"))
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("CreateWarehouse", observer -> client.createWarehouse(request, authorization, observer),
                HttpStatus.CREATED, CREATED_MESSAGE, InventoryRestMapper::toWarehouse);
        });
    }

    /**
     * It replaces all the fields and requires {@code INVENTORY_MANAGE}. {@code isDefault} moves the default one to this
     * one. {@code name} can only be left empty in the one the system created. 409 if the version is not the current one.
     */
    @PutMapping("/{warehouseId}")
    @ResponseBodyType(WarehouseBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("warehouseId") String warehouseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, UPDATE_PROPERTIES);
            var request = UpdateWarehouseRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setWarehouseId(warehouseId)
                .setCode(orEmpty(validator.requiredText(json, "code")))
                .setName(validator.optionalText(json, "name"))
                .setAddress(validator.optionalText(json, "address"))
                .setActive(validator.requiredBoolean(json, "active"))
                .setIsDefault(validator.requiredBoolean(json, "isDefault"))
                .setVersion(validator.requiredLong(json, "version"))
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("UpdateWarehouse", observer -> client.updateWarehouse(request, authorization, observer),
                HttpStatus.OK, UPDATED_MESSAGE, InventoryRestMapper::toWarehouse);
        });
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
