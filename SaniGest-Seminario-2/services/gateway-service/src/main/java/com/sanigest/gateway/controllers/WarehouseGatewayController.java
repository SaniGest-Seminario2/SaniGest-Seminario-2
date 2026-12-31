package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.catalog.v1.CreateWarehouseRequest;
import com.sanigest.contract.catalog.v1.ListWarehousesRequest;
import com.sanigest.contract.catalog.v1.UpdateWarehouseRequest;
import com.sanigest.gateway.dtos.WarehouseBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.InventoryRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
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

    static final String LISTED_MESSAGE = "Almacenes obtenidos";
    static final String CREATED_MESSAGE = "Almacén registrado correctamente";
    static final String UPDATED_MESSAGE = "Almacén actualizado correctamente";
    static final Set<String> CREATE_PROPERTIES = Set.of("code", "name", "address");
    static final Set<String> UPDATE_PROPERTIES = Set.of("code", "name", "address", "active", "isDefault", "version");

    private final InventoryServiceClient client;

    public WarehouseGatewayController(InventoryServiceClient client) {
        this.client = client;
    }

    /** All of them, the default one first; it requires {@code INVENTORY_READ}. There is always one. Safe to retry. */
    @GetMapping
    @Returns(value = WarehouseBody.class, in = List.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = ListWarehousesRequest.newBuilder().setCompanyId(shape.companyId(companyId)).build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ListWarehouses", observer -> client.listWarehouses(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, InventoryRestMapper::warehouses);
    }

    /** Active and not the default; it requires {@code INVENTORY_MANAGE}. 400 if the code or the name is already used. */
    @PostMapping
    @Returns(WarehouseBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, CREATE_PROPERTIES);
            var request = CreateWarehouseRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setCode(orEmpty(shape.requiredText(json, "code")))
                .setName(orEmpty(shape.requiredText(json, "name")))
                .setAddress(shape.optionalText(json, "address"))
                .build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("CreateWarehouse", observer -> client.createWarehouse(request, authorization, observer),
                HttpStatus.CREATED, CREATED_MESSAGE, InventoryRestMapper::warehouse);
        });
    }

    /**
     * It replaces all the fields and requires {@code INVENTORY_MANAGE}. {@code isDefault} moves the default one to this
     * one. {@code name} can only be left empty in the one the system created. 409 if the version is not the current one.
     */
    @PutMapping("/{warehouseId}")
    @Returns(WarehouseBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("warehouseId") String warehouseId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, UPDATE_PROPERTIES);
            var request = UpdateWarehouseRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setWarehouseId(warehouseId)
                .setCode(orEmpty(shape.requiredText(json, "code")))
                .setName(shape.optionalText(json, "name"))
                .setAddress(shape.optionalText(json, "address"))
                .setActive(shape.requiredBoolean(json, "active"))
                .setIsDefault(shape.requiredBoolean(json, "isDefault"))
                .setVersion(shape.requiredLong(json, "version"))
                .build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("UpdateWarehouse", observer -> client.updateWarehouse(request, authorization, observer),
                HttpStatus.OK, UPDATED_MESSAGE, InventoryRestMapper::warehouse);
        });
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Tipo de contenido no soportado",
            "Content-Type: Debe ser application/json");
    }
}
