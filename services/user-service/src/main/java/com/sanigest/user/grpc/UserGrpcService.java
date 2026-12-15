package com.sanigest.user.grpc;

import com.sanigest.contract.user.v1.BootstrapUserRequest;
import com.sanigest.contract.user.v1.GetCurrentUserRequest;
import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserServiceGrpc;

import com.sanigest.errors.ErrorMapper;
import com.sanigest.errors.ServiceException;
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
    public void bootstrapUser(
        BootstrapUserRequest request,
        StreamObserver<UserResponse> observer
    ) {
        try {
            AuthenticatedIdentity identity =
                getAuthenticatedIdentity();

            var user = service.bootstrap(identity);

            observer.onNext(
                UserGrpcMapper.toProto(user)
            );

            observer.onCompleted();

        } catch (ServiceException e) {
            observer.onError(ErrorMapper.toGrpc(e));

        } catch (Exception e) {
            log.error("Error al aprovisionar el usuario", e);
            observer.onError(ErrorMapper.toGrpc(e));
        }
    }

    @Override
    public void getCurrentUser(
        GetCurrentUserRequest request,
        StreamObserver<UserResponse> observer
    ) {
        try {
            AuthenticatedIdentity identity =
                getAuthenticatedIdentity();

            var user = service.getCurrentUser(identity);

            observer.onNext(
                UserGrpcMapper.toProto(user)
            );

            observer.onCompleted();

        } catch (ServiceException e) {
            observer.onError(ErrorMapper.toGrpc(e));

        } catch (Exception e) {
            log.error("Error al consultar el usuario actual", e);
            observer.onError(ErrorMapper.toGrpc(e));
        }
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