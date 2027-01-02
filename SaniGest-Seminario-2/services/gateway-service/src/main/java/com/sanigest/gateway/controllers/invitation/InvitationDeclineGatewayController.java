package com.sanigest.gateway.controllers.invitation;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.company.v1.DeclineInvitationRequest;
import com.sanigest.gateway.dtos.invitation.DeclinedInvitationBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.company.CompanyRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.http.response.ApiResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Mono;

/**
 * {@code POST /invitations/{invitationId}/decline}: the recipient declines their invitation. It carries no body or
 * token;
 * Company Service authorizes with the JWT's current verified email checked against User Service. Only the form (UUID)
 * and the presence of credentials are validated here. Idempotent for the same recipient; it is not retried.
 */
@RestController
@RequestMapping("/invitations")
public class InvitationDeclineGatewayController {

    private final CompanyServiceClient client;

    public InvitationDeclineGatewayController(CompanyServiceClient client) {
        this.client = client;
    }

    @PostMapping("/{invitationId}/decline")
    @ResponseBodyType(DeclinedInvitationBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> decline(@PathVariable("invitationId") String invitationId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = DeclineInvitationRequest.newBuilder()
            .setInvitationId(validator.requireUuid("invitationId", invitationId)).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("DeclineInvitation", observer -> client.declineInvitation(request, authorization, observer),
            HttpStatus.OK, "Invitation declined", CompanyRestMapper::toDeclined);
    }
}
