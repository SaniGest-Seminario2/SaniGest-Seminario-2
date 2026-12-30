package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.company.v1.DeclineInvitationRequest;
import com.sanigest.gateway.dtos.DeclinedInvitationBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.CompanyRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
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
    @Returns(DeclinedInvitationBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> decline(@PathVariable("invitationId") String invitationId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = DeclineInvitationRequest.newBuilder()
            .setInvitationId(shape.uuid("invitationId", invitationId)).build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("DeclineInvitation", observer -> client.declineInvitation(request, authorization, observer),
            HttpStatus.OK, "Invitación rechazada", CompanyRestMapper::declined);
    }
}
