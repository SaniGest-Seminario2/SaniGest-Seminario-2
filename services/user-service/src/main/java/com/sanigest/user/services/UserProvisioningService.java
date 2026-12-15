package com.sanigest.user.services;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.user.dtos.AuthenticatedIdentity;
import com.sanigest.user.entity.User;
import com.sanigest.user.enums.UserStatus;
import com.sanigest.user.repository.UserRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class UserProvisioningService {

        private final UserRepository repository;

        public UserProvisioningService(
                        UserRepository repository) {
                this.repository = repository;
        }

        @Transactional
        public User provision(
                        AuthenticatedIdentity identity) {
                validate(identity);

                User user = repository
                                .findByIdentityIssuerAndIdentitySubject(
                                                identity.issuer(),
                                                identity.subject())
                                .orElseGet(() -> createIfAbsent(identity));

                validateStatus(user);

                return user;
        }

        private User createIfAbsent(
                        AuthenticatedIdentity identity) {
                int insertedRows = repository.insertIfAbsent(
                                UUID.randomUUID(),
                                identity.issuer(),
                                identity.subject(),
                                identity.firstName(),
                                identity.lastName(),
                                identity.email());

                return repository
                                .findByIdentityIssuerAndIdentitySubject(
                                                identity.issuer(),
                                                identity.subject())
                                .orElseThrow(() -> {
                                        if (insertedRows == 0
                                                        && repository.existsByEmail(identity.email())) {

                                                return new ServiceException(
                                                                ErrorCode.ALREADY_EXISTS,
                                                                "No se pudo aprovisionar la identidad");
                                        }

                                        return new ServiceException(
                                                        ErrorCode.INTERNAL,
                                                        "No se pudo aprovisionar el usuario");
                                });
        }

        private void validate(
                        AuthenticatedIdentity identity) {
                if (identity == null
                                || isBlank(identity.issuer())
                                || isBlank(identity.subject())) {

                        throw new ServiceException(
                                        ErrorCode.UNAUTHENTICATED,
                                        "Identidad inválida");
                }

                if (!identity.emailVerified()) {
                        throw new ServiceException(
                                        ErrorCode.PERMISSION_DENIED,
                                        "Debe verificar su correo electrónico");
                }

                if (isBlank(identity.firstName())
                                || isBlank(identity.lastName())
                                || isBlank(identity.email())) {

                        throw new ServiceException(
                                        ErrorCode.INVALID_ARGUMENT,
                                        "El perfil de identidad está incompleto");
                }
        }

        private void validateStatus(User user) {
                if (user.getStatus() != UserStatus.ACTIVE) {
                        throw new ServiceException(
                                        ErrorCode.PERMISSION_DENIED,
                                        "La cuenta no se encuentra activa");
                }
        }

        private boolean isBlank(String value) {
                return value == null || value.isBlank();
        }
}