package com.sanigest.user.services;

import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.user.dtos.AuthenticatedIdentity;
import com.sanigest.user.dtos.UserResponse;
import com.sanigest.user.enums.UserStatus;
import com.sanigest.user.mappers.UserMapper;
import com.sanigest.user.repository.UserRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {
        private final UserRepository repository;
        private final UserProvisioningService provisioningService;

        public UserService(UserRepository repository, UserProvisioningService provisioningService) {
                this.repository = repository;
                this.provisioningService = provisioningService;
        }

        public UserResponse bootstrap(
                        AuthenticatedIdentity identity) {
                return UserMapper.toResponse(
                                provisioningService.provision(identity));
        }

        @Transactional(readOnly = true)
        public UserResponse getById(UUID userId) {
                return repository.findById(userId)
                                .map(UserMapper::toResponse)
                                .orElseThrow(() -> new ServiceException(
                                                ErrorCode.NOT_FOUND,
                                                "Usuario no encontrado"));
        }

        @Transactional(readOnly = true)
        public List<UserResponse> getByIds(
                        Collection<UUID> userIds) {
                return repository.findAllById(userIds)
                                .stream()
                                .map(UserMapper::toResponse)
                                .toList();
        }

        @Transactional(readOnly = true)
        public UserResponse getByIdentity(
                        String issuer,
                        String subject) {
                return repository
                                .findByIdentityIssuerAndIdentitySubject(
                                                issuer,
                                                subject)
                                .map(UserMapper::toResponse)
                                .orElseThrow(() -> new ServiceException(
                                                ErrorCode.NOT_FOUND,
                                                "Usuario no encontrado"));
        }

        @Transactional(readOnly = true)
        public UserResponse getCurrentUser(
                        AuthenticatedIdentity identity) {
                if (identity == null
                                || identity.issuer() == null
                                || identity.issuer().isBlank()
                                || identity.subject() == null
                                || identity.subject().isBlank()) {

                        throw new ServiceException(
                                        ErrorCode.UNAUTHENTICATED,
                                        CommonErrors.INVALID_IDENTITY);
                }

                if (!identity.emailVerified()) {
                        throw new ServiceException(
                                        ErrorCode.PERMISSION_DENIED,
                                        CommonErrors.EMAIL_NOT_VERIFIED);
                }

                UserResponse user = getByIdentity(
                                identity.issuer(),
                                identity.subject());

                if (user.status() != UserStatus.ACTIVE) {
                        throw new ServiceException(
                                        ErrorCode.PERMISSION_DENIED,
                                        CommonErrors.ACCOUNT_INACTIVE);
                }

                return user;
        }
}
