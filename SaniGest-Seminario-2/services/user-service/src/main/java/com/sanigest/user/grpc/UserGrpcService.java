package com.sanigest.user.grpc;

import com.sanigest.contract.user.v1.BootstrapUserRequest;
import com.sanigest.contract.user.v1.ChangePasswordRequest;
import com.sanigest.contract.user.v1.ChangePasswordResponse;
import com.sanigest.contract.user.v1.GetCurrentUserRequest;
import com.sanigest.contract.user.v1.GetUserProfilesRequest;
import com.sanigest.contract.user.v1.GetUserProfilesResponse;
import com.sanigest.contract.user.v1.UpdateCurrentUserRequest;
import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserServiceGrpc;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.errors.grpc.GrpcUnaryHandler;
import com.sanigest.security.grpc.GrpcSecurityContext;
import com.sanigest.user.dtos.AuthenticatedIdentity;
import com.sanigest.user.mappers.UserGrpcMapper;
import com.sanigest.user.service.PasswordService;
import com.sanigest.user.service.UserProfileService;
import com.sanigest.user.service.UserService;

import io.grpc.stub.StreamObserver;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class UserGrpcService
        extends UserServiceGrpc.UserServiceImplBase {

    private static final Logger log =
        LoggerFactory.getLogger(UserGrpcService.class);

    private final UserService service;
    private final UserProfileService profiles;
    private final PasswordService passwords;

    public UserGrpcService(UserService service, UserProfileService profiles, PasswordService passwords) {
        this.service = service;
        this.profiles = profiles;
        this.passwords = passwords;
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

    @Override
    public void updateCurrentUser(UpdateCurrentUserRequest request, StreamObserver<UserResponse> observer) {
        GrpcUnaryHandler.unary(log, "UpdateCurrentUser", observer,
            () -> UserGrpcMapper.toProto(service.updateCurrentUser(getAuthenticatedIdentity(),
                request.hasPhone() ? request.getPhone() : null, request.hasLocale() ? request.getLocale() : null)));
    }

    @Override
    public void changePassword(ChangePasswordRequest request, StreamObserver<ChangePasswordResponse> observer) {
        GrpcUnaryHandler.unary(log, "ChangePassword", observer, () -> {
            passwords.change(getAuthenticatedIdentity(), request.getCurrentPassword(), request.getNewPassword());
            return ChangePasswordResponse.getDefaultInstance();
        });
    }

    /**
     * Service to service only: the {@code service-auth} matrix limits who invokes it and the caller already
     * authorized the user over those IDs. It equally requires a valid user JWT (delegated operation).
     */
    @Override
    public void getUserProfiles(GetUserProfilesRequest request, StreamObserver<GetUserProfilesResponse> observer) {
        GrpcUnaryHandler.unary(log, "GetUserProfiles", observer,
            () -> UserGrpcMapper.toProto(profiles.getProfiles(parseIds(request.getUserIdsList()), request.getQuery())));
    }

    private static List<UUID> parseIds(List<String> values) {
        if (values.size() > UserProfileService.MAX_IDS) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT,
                "userIds: itemsBetween(min=1|max=" + UserProfileService.MAX_IDS + ")");
        }
        var ids = new ArrayList<UUID>(values.size());
        for (String value : values) {
            try {
                UUID id = UUID.fromString(value);
                // UUID.fromString accepts abbreviated forms; the canonical form is required.
                if (!id.toString().equalsIgnoreCase(value)) throw new IllegalArgumentException();
                ids.add(id);
            } catch (IllegalArgumentException exception) {
                throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "userIds: mustContainUuids");
            }
        }
        return ids;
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