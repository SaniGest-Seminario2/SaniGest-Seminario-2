package com.sanigest.user.services;

import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.user.dtos.AuthenticatedIdentity;
import com.sanigest.user.dtos.UserResponse;
import com.sanigest.user.entity.User;
import com.sanigest.user.enums.UserStatus;
import com.sanigest.user.mappers.UserMapper;
import com.sanigest.user.repository.UserRepository;
import com.sanigest.validation.DominicanPhone;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {
        /** Interface languages: the same as the frontend's {@code LOCALES}. */
        private static final List<String> LOCALES = List.of("es-DO", "en-US");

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
                validateIdentity(identity);

                UserResponse user = getByIdentity(
                                identity.issuer(),
                                identity.subject());

                validateStatus(user.status());

                return user;
        }

        /**
         * Changes the authenticated user's phone number (blank removes it) and language; a null value is not
         * touched. The row is locked so as not to overwrite a simultaneous synchronization of Keycloak's fields.
         */
        @Transactional
        public UserResponse updateCurrentUser(AuthenticatedIdentity identity, String phone, String locale) {
                validateIdentity(identity);
                String newPhone = phone == null ? "" : phone.strip();
                if (!newPhone.isEmpty() && !newPhone.matches(DominicanPhone.PATTERN)) {
                        throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "phone: " + DominicanPhone.MESSAGE);
                }
                if (locale != null && !LOCALES.contains(locale)) {
                        throw new ServiceException(ErrorCode.INVALID_ARGUMENT,
                                        "locale: Valores permitidos: " + String.join(", ", LOCALES));
                }

                User user = repository.findByIdentityForUpdate(identity.issuer(), identity.subject())
                                .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Usuario no encontrado"));
                validateStatus(user.getStatus());
                if (phone != null) user.changePhone(newPhone);
                if (locale != null) user.changeLocale(locale);
                // The flush sets updatedAt before building the response.
                return UserMapper.toResponse(repository.saveAndFlush(user));
        }

        private static void validateIdentity(AuthenticatedIdentity identity) {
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
        }

        private static void validateStatus(UserStatus status) {
                if (status != UserStatus.ACTIVE) {
                        throw new ServiceException(
                                        ErrorCode.PERMISSION_DENIED,
                                        CommonErrors.ACCOUNT_INACTIVE);
                }
        }
}
