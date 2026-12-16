package com.sanigest.user.grpc;

import com.sanigest.contract.user.v1.BootstrapUserRequest;
import com.sanigest.contract.user.v1.GetCurrentUserRequest;
import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserServiceGrpc;

import com.sanigest.errors.GrpcUnaryHandler;
import com.sanigest.security.grpc.GrpcSecurityContext;
import com.sanigest.user.dtos.AuthenticatedIdentity;
import com.sanigest.user.mappers.UserGrpcMapper;
import com.sanigest.user.services.UserService;

import io.grpc.stub.StreamObserver;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class UserGrpcService
        extends UserServiceGrpc.UserServiceImplBase {

    private static final Logger log =
        LoggerFactory.getLogger(UserGrpcService.class);

    private final UserService service;

    public UserGrpcService(UserService service) {
        this.service = service;
    }

    @Override
    public void bootstrapUser(BootstrapUserRequest request, StreamObserver<UserResponse> observer) {
        GrpcUnaryHandler.unary(log, "BootstrapUser", observer,
            () -> UserGrpcMapper.toProto(service.bootstrap(getAuthenticatedIdentity())));
    }

    @Override
    public void getCurrentUser(GetCurrentUserRequest request, StreamObserver<UserResponse> observer) {
        GrpcUnaryHandler.unary(log, "GetCurrentUser", observer,
            () -> UserGrpcMapper.toProto(service.getCurrentUser(getAuthenticatedIdentity())));
    }

    private AuthenticatedIdentity getAuthenticatedIdentity() {
        return new AuthenticatedIdentity(
            GrpcSecurityContext.getIssuer(),
            GrpcSecurityContext.getSubject(),
            GrpcSecurityContext.getFirstName(),
            GrpcSecurityContext.getLastName(),
            GrpcSecurityContext.getEmail(),
            GrpcSecurityContext.isEmailVerified(),
            GrpcSecurityContext.getJwt() == null ? null : GrpcSecurityContext.getJwt().getIssuedAt()
        );
    }
}