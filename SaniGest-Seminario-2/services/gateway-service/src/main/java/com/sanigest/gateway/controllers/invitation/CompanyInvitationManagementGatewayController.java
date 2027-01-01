package com.sanigest.gateway.controllers.invitation;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.company.v1.CompanyRole;
import com.sanigest.contract.company.v1.GetInvitationRequest;
import com.sanigest.contract.company.v1.InvitationSort;
import com.sanigest.contract.company.v1.InvitationStatus;
import com.sanigest.contract.company.v1.ListInvitationsRequest;
import com.sanigest.contract.company.v1.ResendInvitationRequest;
import com.sanigest.contract.company.v1.RevokeInvitationRequest;
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.dtos.invitation.InvitationDetailBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.company.CompanyRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.Locale;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Mono;

/**
 * Life cycle of a company's invitations: list, detail, revocation and resend. Creation is still in
 * {@link CompanyInvitationGatewayController}. Revoking is idempotent; resending rotates the token (the previous link
 * stops working) and is limited by a minimum wait and a maximum of resends (429). No response includes tokens.
 */
@RestController
@RequestMapping("/companies/{companyId}/invitations")
public class CompanyInvitationManagementGatewayController {

    static final String STATUSES = "PENDING, ACCEPTED, EXPIRED, REVOKED";
    static final String SORTS = "createdAt,desc; createdAt,asc; expiresAt,asc; expiresAt,desc";
    static final int MAX_EMAIL = 254;

    private final CompanyServiceClient client;

    public CompanyInvitationManagementGatewayController(CompanyServiceClient client) {
        this.client = client;
    }

    /** {@code ?page=0&size=20&status=PENDING&role=CASHIER&email=a@b.com&sort=createdAt,desc}. */
    @GetMapping
    @ResponseBodyType(value = InvitationDetailBody.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "role", required = false) String role,
            @RequestParam(value = "email", required = false) String email,
            @RequestParam(value = "sort", required = false) String sort) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var builder = ListInvitationsRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .setStatus(validator.enumParam("status", status, CompanyRestMapper::parseInvitationStatus,
                InvitationStatus.INVITATION_STATUS_UNSPECIFIED, STATUSES))
            .setRole(validator.enumParam("role", role, CompanyRestMapper::parseRole,
                CompanyRole.COMPANY_ROLE_UNSPECIFIED,
                CompanyRestMapper.ROLES))
            .setSort(validator.enumParam("sort", sort, CompanyInvitationManagementGatewayController::parseSort,
                InvitationSort.INVITATION_SORT_UNSPECIFIED, SORTS));
        if (email != null && !email.isBlank()) {
            if (email.length() > MAX_EMAIL) {
                validator.add("email: maxCharacters(max=" + MAX_EMAIL + ")");
            } else {
                builder.setEmail(email.strip());
            }
        }
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        var request = builder.build();
        return unary("ListInvitations", observer -> client.listInvitations(request, authorization, observer),
            HttpStatus.OK, "Invitations retrieved", CompanyRestMapper::toInvitations);
    }

    @GetMapping("/{invitationId}")
    @ResponseBodyType(InvitationDetailBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("invitationId") String invitationId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = GetInvitationRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setInvitationId(validator.requireUuid("invitationId", invitationId)).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetInvitation", observer -> client.getInvitation(request, authorization, observer),
            HttpStatus.OK, "Invitation retrieved", CompanyRestMapper::toInvitation);
    }

    @PostMapping("/{invitationId}/revoke")
    @ResponseBodyType(InvitationDetailBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> revoke(@PathVariable("companyId") String companyId,
            @PathVariable("invitationId") String invitationId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = RevokeInvitationRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setInvitationId(validator.requireUuid("invitationId", invitationId)).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("RevokeInvitation", observer -> client.revokeInvitation(request, authorization, observer),
            HttpStatus.OK, "Invitation revoked", CompanyRestMapper::toInvitation);
    }

    /** 202: the resend and its event were committed; the email goes out later, asynchronously. */
    @PostMapping("/{invitationId}/resend")
    @ResponseBodyType(InvitationDetailBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> resend(@PathVariable("companyId") String companyId,
            @PathVariable("invitationId") String invitationId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = ResendInvitationRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setInvitationId(validator.requireUuid("invitationId", invitationId)).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ResendInvitation", observer -> client.resendInvitation(request, authorization, observer),
            HttpStatus.ACCEPTED, "Invitation resent", CompanyRestMapper::toInvitation);
    }

    static InvitationSort parseSort(String value) {
        return switch (value.toLowerCase(Locale.ROOT).replace(" ", "")) {
            case "createdat,desc" -> InvitationSort.INVITATION_SORT_CREATED_AT_DESC;
            case "createdat,asc" -> InvitationSort.INVITATION_SORT_CREATED_AT_ASC;
            case "expiresat,asc" -> InvitationSort.INVITATION_SORT_EXPIRES_AT_ASC;
            case "expiresat,desc" -> InvitationSort.INVITATION_SORT_EXPIRES_AT_DESC;
            default -> null;
        };
    }
}
