package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.company.v1.ListMyCompaniesRequest;
import com.sanigest.contract.company.v1.ListMyInvitationsRequest;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.CompanyRestMapper;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.http.response.ApiResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Mono;

/**
 * Consultas del usuario autenticado que cruzan empresas: sus empresas (selector de empresa activa) y sus invitaciones
 * pendientes. El usuario sale siempre del JWT que Company Service vuelve a validar; nunca de la URL.
 */
@RestController
@RequestMapping("/users/me")
public class MyAccountGatewayController {

    private final CompanyServiceClient client;

    public MyAccountGatewayController(CompanyServiceClient client) {
        this.client = client;
    }

    @GetMapping("/companies")
    public Mono<ResponseEntity<ApiResponse<?>>> myCompanies(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return unary("ListMyCompanies",
            observer -> client.listMyCompanies(ListMyCompaniesRequest.getDefaultInstance(), authorization, observer),
            HttpStatus.OK, "Empresas del usuario", CompanyRestMapper::myCompanies);
    }

    @GetMapping("/invitations")
    public Mono<ResponseEntity<ApiResponse<?>>> myInvitations(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return unary("ListMyInvitations",
            observer -> client.listMyInvitations(ListMyInvitationsRequest.getDefaultInstance(), authorization, observer),
            HttpStatus.OK, "Invitaciones pendientes", CompanyRestMapper::myInvitations);
    }
}
