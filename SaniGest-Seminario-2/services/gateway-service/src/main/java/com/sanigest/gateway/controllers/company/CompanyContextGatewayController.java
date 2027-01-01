package com.sanigest.gateway.controllers.company;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.company.v1.CheckPermissionsRequest;
import com.sanigest.contract.company.v1.GetCompanyRequest;
import com.sanigest.contract.company.v1.GetMyMembershipRequest;
import com.sanigest.contract.company.v1.GetMyPermissionsRequest;
import com.sanigest.contract.company.v1.TransferOwnershipRequest;
import com.sanigest.gateway.dtos.company.CompanyBody;
import com.sanigest.gateway.dtos.company.EffectivePermissionsBody;
import com.sanigest.gateway.dtos.company.MembershipBody;
import com.sanigest.gateway.dtos.company.OwnershipTransferBody;
import com.sanigest.gateway.dtos.company.PermissionCheckBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.company.CompanyRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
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
 * Active company: company data, one's own membership and permissions, permission check and ownership transfer.
 * Company Service authorizes each operation against the actor's membership in {@code companyId}; only the form is
 * validated here. The denials do not reveal whether the company exists.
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
    @ResponseBodyType(CompanyBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> getCompany(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        long id = validator.companyId(companyId);
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        var request = GetCompanyRequest.newBuilder().setCompanyId(id).build();
        return unary("GetCompany", observer -> client.getCompany(request, authorization, observer),
            HttpStatus.OK, "Company retrieved", CompanyRestMapper::toCompany);
    }

    @GetMapping("/members/me")
    @ResponseBodyType(MembershipBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> myMembership(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        long id = validator.companyId(companyId);
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        var request = GetMyMembershipRequest.newBuilder().setCompanyId(id).build();
        return unary("GetMyMembership", observer -> client.getMyMembership(request, authorization, observer),
            HttpStatus.OK, "Membership retrieved", CompanyRestMapper::toMembership);
    }

    @GetMapping("/permissions/me")
    @ResponseBodyType(EffectivePermissionsBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> myPermissions(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        long id = validator.companyId(companyId);
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        var request = GetMyPermissionsRequest.newBuilder().setCompanyId(id).build();
        return unary("GetMyPermissions", observer -> client.getMyPermissions(request, authorization, observer),
            HttpStatus.OK, "Permisos efectivos", CompanyRestMapper::toPermissions);
    }

    /** Body: {@code {"permissions": ["INVOICES_CREATE", ...]}} (1..50). Company Service validates the names. */
    @PostMapping("/permissions/check")
    @ResponseBodyType(PermissionCheckBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> checkPermissions(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            long id = validator.companyId(companyId);
            var permissions = validator.requiredTextList(json, "permissions", MAX_CHECKED_PERMISSIONS);
            validator.onlyAllowed(json, CHECK_PROPERTIES);
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            var request = CheckPermissionsRequest.newBuilder().setCompanyId(id).addAllPermissions(permissions).build();
            return unary("CheckPermissions", observer -> client.checkPermissions(request, authorization, observer),
                HttpStatus.OK, "Permissions evaluated", CompanyRestMapper::permissionCheck);
        });
    }

    /**
     * Body: {@code {"newOwnerUserId": "<internal uuid>"}}. OWNER only; the previous one becomes ADMIN. It is
     * not
     * retried: after a deadline, the transfer may have been committed and a new attempt will get 403.
     */
    @PostMapping("/transfer-ownership")
    @ResponseBodyType(OwnershipTransferBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> transferOwnership(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            long id = validator.companyId(companyId);
            String newOwner = validator.requiredText(json, "newOwnerUserId");
            String canonical = newOwner == null ? "" : validator.requireUuid("newOwnerUserId", newOwner);
            validator.onlyAllowed(json, TRANSFER_PROPERTIES);
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            var request = TransferOwnershipRequest.newBuilder().setCompanyId(id).setNewOwnerUserId(canonical).build();
            return unary("TransferOwnership", observer -> client.transferOwnership(request, authorization, observer),
                HttpStatus.OK, "Ownership transferred", CompanyRestMapper::transfer);
        });
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
