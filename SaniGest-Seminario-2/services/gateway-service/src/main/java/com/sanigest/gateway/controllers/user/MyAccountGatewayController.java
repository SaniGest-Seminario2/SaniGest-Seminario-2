package com.sanigest.gateway.controllers.user;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.company.v1.ListMyCompaniesRequest;
import com.sanigest.contract.company.v1.ListMyInvitationsRequest;
import com.sanigest.gateway.dtos.company.MyCompanyBody;
import com.sanigest.gateway.dtos.invitation.MyInvitationBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.company.CompanyRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.List;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Mono;

/**
 * Queries of the authenticated user that span companies: their companies (active company selector) and their pending
 * invitations. The user always comes from the JWT that Company Service validates again; never from the URL.
 */
@RestController
@RequestMapping("/users/me")
public class MyAccountGatewayController {

    private final CompanyServiceClient client;

    public MyAccountGatewayController(CompanyServiceClient client) {
        this.client = client;
    }

    @GetMapping("/companies")
    @ResponseBodyType(value = MyCompanyBody.class, in = List.class)
    public Mono<ResponseEntity<ApiResponse<?>>> myCompanies(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return unary("ListMyCompanies",
            observer -> client.listMyCompanies(ListMyCompaniesRequest.getDefaultInstance(), authorization, observer),
            HttpStatus.OK, "Companies of the user", CompanyRestMapper::myCompanies);
    }

    @GetMapping("/invitations")
    @ResponseBodyType(value = MyInvitationBody.class, in = List.class)
    public Mono<ResponseEntity<ApiResponse<?>>> myInvitations(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return unary("ListMyInvitations",
            observer -> client.listMyInvitations(ListMyInvitationsRequest.getDefaultInstance(), authorization, observer),
            HttpStatus.OK, "Invitaciones pendientes", CompanyRestMapper::myInvitations);
    }
}
