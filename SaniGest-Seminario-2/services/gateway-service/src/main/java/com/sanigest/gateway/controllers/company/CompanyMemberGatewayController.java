package com.sanigest.gateway.controllers.company;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.company.v1.CompanyRole;
import com.sanigest.contract.company.v1.GetMemberRequest;
import com.sanigest.contract.company.v1.ListMembersRequest;
import com.sanigest.contract.company.v1.MemberActionRequest;
import com.sanigest.contract.company.v1.MembershipStatus;
import com.sanigest.contract.company.v1.UpdateMemberRoleRequest;
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.dtos.company.MembershipBody;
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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.UnsupportedMediaTypeStatusException;

import reactor.core.publisher.Mono;

/**
 * Administration of a company's members. Company Service applies RBAC, the delegation policy (no escalation, nobody
 * manages themselves, the OWNER only changes by transfer) and locks for concurrent operations. {@code userId} is
 * User Service's internal UUID.
 */
@RestController
@RequestMapping("/companies/{companyId}/members")
public class CompanyMemberGatewayController {

    static final String STATUSES = "ACTIVE, SUSPENDED, INACTIVE";
    static final int MAX_QUERY_LENGTH = 100;
    private static final Set<String> ROLE_PROPERTIES = Set.of("role");

    private final CompanyServiceClient client;

    public CompanyMemberGatewayController(CompanyServiceClient client) {
        this.client = client;
    }

    /**
     * {@code ?page=0&size=20&status=ACTIVE&role=CASHIER&q=ana}. Without {@code status}: ACTIVE and SUSPENDED.
     * {@code q} searches first name, last name and email (User Service). Each member includes {@code firstName},
     * {@code lastName} and {@code email}; they are null if User Service did not respond.
     */
    @GetMapping
    @ResponseBodyType(value = MembershipBody.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "role", required = false) String role,
            @RequestParam(value = "q", required = false) String searchText) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        String text = searchText == null ? "" : searchText.strip();
        if (text.length() > MAX_QUERY_LENGTH) {
            validator.add("q: maxCharactersExceeded(max=" + MAX_QUERY_LENGTH + ")");
        }
        var request = ListMembersRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .setStatus(validator.enumParam("status", status, CompanyRestMapper::parseMembershipStatus,
                MembershipStatus.MEMBERSHIP_STATUS_UNSPECIFIED, STATUSES))
            .setRole(validator.enumParam("role", role, CompanyRestMapper::parseRole,
                CompanyRole.COMPANY_ROLE_UNSPECIFIED, CompanyRestMapper.ROLES))
            .setQuery(text)
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListMembers", observer -> client.listMembers(request, authorization, observer),
            HttpStatus.OK, "Members retrieved", CompanyRestMapper::toMembers);
    }

    @GetMapping("/{userId}")
    @ResponseBodyType(MembershipBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("userId") String userId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = GetMemberRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setUserId(validator.requireUuid("userId", userId)).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetMember", observer -> client.getMember(request, authorization, observer),
            HttpStatus.OK, "Member retrieved", CompanyRestMapper::toMembership);
    }

    /** Body: {@code {"role": "CASHIER"}}. OWNER is not assigned here (400 from Company Service). */
    @PatchMapping("/{userId}/role")
    @ResponseBodyType(MembershipBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> updateRole(@PathVariable("companyId") String companyId,
            @PathVariable("userId") String userId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            long id = validator.companyId(companyId);
            String target = validator.requireUuid("userId", userId);
            String roleName = validator.requiredText(json, "role");
            CompanyRole role = roleName == null ? CompanyRole.COMPANY_ROLE_UNSPECIFIED
                : validator.enumParam("role", roleName, CompanyRestMapper::parseRole,
                    CompanyRole.COMPANY_ROLE_UNSPECIFIED, CompanyRestMapper.ROLES);
            validator.onlyAllowed(json, ROLE_PROPERTIES);
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            var request = UpdateMemberRoleRequest.newBuilder().setCompanyId(id).setUserId(target).setRole(role).build();
            return unary("UpdateMemberRole", observer -> client.updateMemberRole(request, authorization, observer),
                HttpStatus.OK, "Role updated", CompanyRestMapper::toMembership);
        });
    }

    @PostMapping("/{userId}/suspend")
    @ResponseBodyType(MembershipBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> suspend(@PathVariable("companyId") String companyId,
            @PathVariable("userId") String userId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        return toAction("SuspendMember", "Member suspended", companyId, userId, authorization,
            (request, observer) -> client.suspendMember(request, authorization, observer));
    }

    @PostMapping("/{userId}/reactivate")
    @ResponseBodyType(MembershipBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> reactivate(@PathVariable("companyId") String companyId,
            @PathVariable("userId") String userId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        return toAction("ReactivateMember", "Member reactivated", companyId, userId, authorization,
            (request, observer) -> client.reactivateMember(request, authorization, observer));
    }

    /** Soft removal (INACTIVE): the history is kept and they can come back through a new invitation. Idempotent. */
    @DeleteMapping("/{userId}")
    @ResponseBodyType(MembershipBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> remove(@PathVariable("companyId") String companyId,
            @PathVariable("userId") String userId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        return toAction("RemoveMember", "Member removed", companyId, userId, authorization,
            (request, observer) -> client.removeMember(request, authorization, observer));
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }

    @FunctionalInterface
    private interface MemberCall {
        void invoke(MemberActionRequest request,
            io.grpc.stub.StreamObserver<com.sanigest.contract.company.v1.MembershipResponse> observer);
    }

    private Mono<ResponseEntity<ApiResponse<?>>> toAction(String operation, String message, String companyId,
            String userId, String authorization, MemberCall call) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = MemberActionRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setUserId(validator.requireUuid("userId", userId)).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary(operation, observer -> call.invoke(request, observer), HttpStatus.OK, message,
            CompanyRestMapper::toMembership);
    }
}
