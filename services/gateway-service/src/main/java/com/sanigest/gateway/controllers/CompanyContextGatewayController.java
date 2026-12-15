package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.company.v1.CheckPermissionsRequest;
import com.sanigest.contract.company.v1.GetCompanyRequest;
import com.sanigest.contract.company.v1.GetMyMembershipRequest;
import com.sanigest.contract.company.v1.GetMyPermissionsRequest;
import com.sanigest.contract.company.v1.TransferOwnershipRequest;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.CompanyRestMapper;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.UnsupportedMediaTypeStatusException;

import reactor.core.publisher.Mono;

/**
 * Empresa activa: datos de la empresa, membresía y permisos propios, comprobación de permisos y transferencia de
 * propiedad. Company Service autoriza cada operación contra la membresía del actor en {@code companyId}; aquí solo se
 * valida la forma. Las denegaciones no revelan si la empresa existe.
 */
@RestController
@RequestMapping("/companies/{companyId}")
public class CompanyContextGatewayController {

    static final int MAX_CHECKED_PERMISSIONS = 50;
    private static final Set<String> CHECK_PROPERTIES = Set.of("permissions");
    private static final Set<String> TRANSFER_PROPERTIES = Set.of("newOwnerUserId");

    private final CompanyServiceClient client;

    public CompanyContextGatewayController(CompanyServiceClient client) {
        this.client = client;
    }

    @GetMapping
    public Mono<ResponseEntity<ApiResponse<?>>> company(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        long id = shape.companyId(companyId);
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        var request = GetCompanyRequest.newBuilder().setCompanyId(id).build();
        return unary("GetCompany", observer -> client.getCompany(request, authorization, observer),
            HttpStatus.OK, "Empresa obtenida", CompanyRestMapper::company);
    }

    @GetMapping("/members/me")
    public Mono<ResponseEntity<ApiResponse<?>>> myMembership(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        long id = shape.companyId(companyId);
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        var request = GetMyMembershipRequest.newBuilder().setCompanyId(id).build();
        return unary("GetMyMembership", observer -> client.getMyMembership(request, authorization, observer),
            HttpStatus.OK, "Membresía obtenida", CompanyRestMapper::membership);
    }

    @GetMapping("/permissions/me")
    public Mono<ResponseEntity<ApiResponse<?>>> myPermissions(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        long id = shape.companyId(companyId);
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        var request = GetMyPermissionsRequest.newBuilder().setCompanyId(id).build();
        return unary("GetMyPermissions", observer -> client.getMyPermissions(request, authorization, observer),
            HttpStatus.OK, "Permisos efectivos", CompanyRestMapper::permissions);
    }

    /** Cuerpo: {@code {"permissions": ["INVOICES_CREATE", ...]}} (1..50). Los nombres los valida Company Service. */
    @PostMapping("/permissions/check")
    public Mono<ResponseEntity<ApiResponse<?>>> checkPermissions(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            long id = shape.companyId(companyId);
            var permissions = shape.requiredTextList(json, "permissions", MAX_CHECKED_PERMISSIONS);
            shape.onlyAllowed(json, CHECK_PROPERTIES);
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            var request = CheckPermissionsRequest.newBuilder().setCompanyId(id).addAllPermissions(permissions).build();
            return unary("CheckPermissions", observer -> client.checkPermissions(request, authorization, observer),
                HttpStatus.OK, "Permisos evaluados", CompanyRestMapper::permissionCheck);
        });
    }

    /**
     * Cuerpo: {@code {"newOwnerUserId": "<uuid interno>"}}. Solo el OWNER; el anterior queda como ADMIN. No se
     * reintenta: tras un deadline, la transferencia pudo confirmarse y un nuevo intento recibirá 403.
     */
    @PostMapping("/transfer-ownership")
    public Mono<ResponseEntity<ApiResponse<?>>> transferOwnership(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            long id = shape.companyId(companyId);
            String newOwner = shape.requiredText(json, "newOwnerUserId");
            String canonical = newOwner == null ? "" : shape.uuid("newOwnerUserId", newOwner);
            shape.onlyAllowed(json, TRANSFER_PROPERTIES);
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            var request = TransferOwnershipRequest.newBuilder().setCompanyId(id).setNewOwnerUserId(canonical).build();
            return unary("TransferOwnership", observer -> client.transferOwnership(request, authorization, observer),
                HttpStatus.OK, "Propiedad transferida", CompanyRestMapper::transfer);
        });
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Tipo de contenido no soportado",
            "Content-Type: Debe ser application/json");
    }
}
