package com.sanigest.user.services;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.user.dtos.AuthenticatedIdentity;
import com.sanigest.user.entity.IdentityAuditEvent;
import com.sanigest.user.entity.User;
import com.sanigest.user.enums.IdentityAuditAction;
import com.sanigest.user.enums.UserStatus;
import com.sanigest.user.repository.IdentityAuditEventRepository;
import com.sanigest.user.repository.UserRepository;

import java.time.Clock;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Aprovisiona y sincroniza la identidad local a partir de un access token ya validado (firma, emisor, audiencia,
 * tipo y algoritmo los comprueba {@code libraries/security} antes de llegar aquí).
 *
 * <p>Reglas, en este orden: la identidad es (issuer, subject), nunca el correo; el correo debe estar verificado; la
 * fila se bloquea ({@code FOR UPDATE}); si no existe se crea con el aprovisionamiento idempotente; si existe, primero
 * se valida el estado interno (una cuenta suspendida o desactivada no se reactiva ni se modifica); después se aplican
 * solo los campos cuya fuente de verdad es Keycloak, y solo si el token es más reciente ({@code iat}) que el último
 * aplicado. El UUID interno no cambia nunca.
 */
@Service
public class UserProvisioningService {

        private static final Logger log = LoggerFactory.getLogger(UserProvisioningService.class);

        static final String EMAIL_IN_USE = "El correo ya está asociado a otra cuenta";

        private final UserRepository repository;
        private final IdentityAuditEventRepository auditRepository;
        private final Clock clock;

        public UserProvisioningService(UserRepository repository, IdentityAuditEventRepository auditRepository,
                        Clock clock) {
                this.repository = repository;
                this.auditRepository = auditRepository;
                this.clock = clock;
        }

        @Transactional
        public User provision(AuthenticatedIdentity identity) {
                validate(identity);

                var existing = repository.findByIdentityForUpdate(identity.issuer(), identity.subject());
                if (existing.isEmpty()) {
                        return createIfAbsent(identity);
                }
                User user = existing.get();
                validateStatus(user);
                synchronize(user, identity);
                return user;
        }

        private User createIfAbsent(AuthenticatedIdentity identity) {
                String email = User.canonicalEmail(identity.email());
                int insertedRows = repository.insertIfAbsent(UUID.randomUUID(), identity.issuer(),
                                identity.subject(), identity.firstName().strip(), identity.lastName().strip(), email,
                                identity.issuedAt());

                // Si otra transacción ganó la carrera para la misma identidad, aquí se espera a que confirme.
                User user = repository.findByIdentityForUpdate(identity.issuer(), identity.subject())
                                .orElseThrow(() -> {
                                        if (insertedRows == 0 && repository.existsByCanonicalEmail(email)) {
                                                return new ServiceException(ErrorCode.ALREADY_EXISTS, EMAIL_IN_USE);
                                        }
                                        return new ServiceException(ErrorCode.INTERNAL,
                                                        "No se pudo aprovisionar el usuario");
                                });
                if (insertedRows == 1) {
                        audit(IdentityAuditAction.USER_PROVISIONED, user.getId(), null, identity);
                        return user;
                }
                validateStatus(user);
                synchronize(user, identity);
                return user;
        }

        private void synchronize(User user, AuthenticatedIdentity identity) {
                if (user.isStaleIdentity(identity.issuedAt())) {
                        // Un token igual o más antiguo que el último aplicado no revierte nada: se responde con el
                        // estado almacenado.
                        return;
                }
                String email = User.canonicalEmail(identity.email());
                if (!email.equals(User.canonicalEmail(user.getEmail()))
                                && repository.existsOtherWithEmail(email, user.getId())) {
                        throw new ServiceException(ErrorCode.ALREADY_EXISTS, EMAIL_IN_USE);
                }
                Set<String> changed = user.synchronizeIdentity(identity.firstName(), identity.lastName(),
                                identity.email(), identity.emailVerified(), identity.issuedAt());
                if (changed.isEmpty()) {
                        return;
                }
                try {
                        repository.saveAndFlush(user);
                } catch (DataIntegrityViolationException e) {
                        // Carrera con otra cuenta que tomó el mismo correo entre la comprobación y la escritura: la
                        // restricción única decide; la transacción se revierte completa.
                        throw new ServiceException(ErrorCode.ALREADY_EXISTS, EMAIL_IN_USE);
                }
                audit(changed.contains("email") ? IdentityAuditAction.EMAIL_CHANGED
                                : IdentityAuditAction.PROFILE_SYNCHRONIZED, user.getId(), changed, identity);
                log.info("Identidad sincronizada userId={} fields={}", user.getId(), String.join(",", changed));
        }

        private void audit(IdentityAuditAction action, UUID userId, Set<String> changed,
                        AuthenticatedIdentity identity) {
                auditRepository.save(new IdentityAuditEvent(clock.instant(), action, userId,
                                changed == null ? null : String.join(",", changed), identity.issuedAt(),
                                CorrelationId.current()));
        }

        private void validate(AuthenticatedIdentity identity) {
                if (identity == null || isBlank(identity.issuer()) || isBlank(identity.subject())) {
                        throw new ServiceException(ErrorCode.UNAUTHENTICATED, "Identidad inválida");
                }
                if (identity.issuedAt() == null) {
                        // Sin iat no se puede ordenar el cambio respecto de los ya aplicados.
                        throw new ServiceException(ErrorCode.UNAUTHENTICATED, "Identidad inválida");
                }
                if (!identity.emailVerified()) {
                        throw new ServiceException(ErrorCode.PERMISSION_DENIED,
                                        "Debe verificar su correo electrónico");
                }
                if (isBlank(identity.firstName()) || isBlank(identity.lastName()) || isBlank(identity.email())) {
                        throw new ServiceException(ErrorCode.INVALID_ARGUMENT,
                                        "El perfil de identidad está incompleto");
                }
        }

        private void validateStatus(User user) {
                if (user.getStatus() != UserStatus.ACTIVE) {
                        throw new ServiceException(ErrorCode.PERMISSION_DENIED, "La cuenta no se encuentra activa");
                }
        }

        private boolean isBlank(String value) {
                return value == null || value.isBlank();
        }
}
