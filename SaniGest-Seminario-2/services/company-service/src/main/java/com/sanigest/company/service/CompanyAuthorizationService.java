package com.sanigest.company.service;

import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.CompanyPermission;
import com.sanigest.company.enums.MembershipStatus;
import com.sanigest.company.policy.CompanyRolePermissions;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.sanigest.company.dtos.CompanyAccess;

/**
 * Evalúa la autorización empresarial (RBAC) de un actor dentro de una empresa concreta.
 * <ul>
 *   <li>Deniega por defecto: sin membresía ACTIVE, sin rol o sin permiso explícito, no hay acceso.</li>
 *   <li>Siempre en el contexto de {@code companyId}: un rol en una empresa nunca autoriza en otra.</li>
 *   <li>{@code userId} es el UUID interno del actor ya resuelto (CurrentUserResolver), nunca el {@code sub}
 *       de Keycloak ni un valor enviado por el cliente. Este servicio no llama a User Service.</li>
 *   <li>Una sola consulta por evaluación y sin caché: una suspensión se aplica en la siguiente consulta.</li>
 *   <li>Los errores de base de datos se propagan; nunca se convierten en una concesión.</li>
 * </ul>
 * Una comprobación aislada no es atómica con la modificación posterior: las operaciones sensibles deben
 * autorizar y modificar dentro de la misma transacción.
 */
@Service
public class CompanyAuthorizationService {

    /** Mensaje único para cualquier denegación: no revela si la empresa o la membresía existen. */
    static final String ACCESS_DENIED = "No tienes permisos para realizar esta operación en la empresa";

    /** Se muestra solo a un miembro cuyo rol sí tiene el permiso: no revela nada a terceros. */
    static final String READ_ONLY = "La empresa está en solo lectura: puede consultar sus datos, pero no modificarlos";

    private final CompanyMembershipRepository memberships;
    private final SubscriptionAccess subscriptions;

    public CompanyAuthorizationService(CompanyMembershipRepository memberships, SubscriptionAccess subscriptions) {
        this.memberships = memberships;
        this.subscriptions = subscriptions;
    }

    @Transactional(readOnly = true)
    public boolean hasPermission(Long companyId, UUID userId, CompanyPermission permission) {
        validate(companyId, userId);
        requireDefined(permission);
        return findActiveAccess(companyId, userId).map(access -> access.can(permission)).orElse(false);
    }

    @Transactional(readOnly = true)
    public CompanyAccess requirePermission(Long companyId, UUID userId, CompanyPermission permission) {
        validate(companyId, userId);
        requireDefined(permission);
        return require(findActiveAccess(companyId, userId), permission);
    }

    /**
     * Como {@link #requirePermission} pero leyendo la membresía del actor con {@code FOR SHARE}: debe invocarse
     * <b>dentro</b> de la transacción de escritura que se autoriza. Una suspensión o cambio de rol concurrente del
     * actor espera al commit, y uno ya confirmado se ve aquí: la autorización no queda obsoleta antes de modificar.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public CompanyAccess requirePermissionLocked(Long companyId, UUID userId, CompanyPermission permission) {
        validate(companyId, userId);
        requireDefined(permission);
        return require(memberships.findByCompanyIdAndUserIdForShare(companyId, userId)
            .filter(m -> m.getStatus() == MembershipStatus.ACTIVE && m.getRole() != null && m.getId() != null)
            .map(m -> access(m, companyId, userId)), permission);
    }

    /** Autoriza una membresía ACTIVE que el caso de uso ya bloqueó en su transacción. */
    CompanyAccess requirePermission(CompanyMembership locked, Long companyId, UUID userId, CompanyPermission permission) {
        return require(Optional.of(access(locked, companyId, userId)), permission);
    }

    private static CompanyAccess require(Optional<CompanyAccess> found, CompanyPermission permission) {
        CompanyAccess access = found.orElseThrow(CompanyAuthorizationService::denied);
        if (access.can(permission)) {
            return access;
        }
        if (access.readOnly() && CompanyRolePermissions.hasPermission(access.role(), permission)) {
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, READ_ONLY);
        }
        throw denied();
    }

    private CompanyAccess access(CompanyMembership m, Long companyId, UUID userId) {
        return new CompanyAccess(m.getId(), companyId, userId, m.getRole(), subscriptions.isReadOnly(companyId),
            subscriptions.planOf(companyId));
    }

    /** Acceso ACTIVE, si existe, sin lanzar: para decisiones informativas (CheckPermissions). */
    @Transactional(readOnly = true)
    public Optional<CompanyAccess> findActiveAccessFor(Long companyId, UUID userId) {
        validate(companyId, userId);
        return findActiveAccess(companyId, userId);
    }

    @Transactional(readOnly = true)
    public CompanyAccess requireActiveMembership(Long companyId, UUID userId) {
        validate(companyId, userId);
        return findActiveAccess(companyId, userId).orElseThrow(CompanyAuthorizationService::denied);
    }

    private Optional<CompanyAccess> findActiveAccess(Long companyId, UUID userId) {
        return memberships.findActiveByCompanyIdAndUserId(companyId, userId)
            // Defensa en profundidad: se vuelve a comprobar lo que la consulta ya filtra.
            .filter(m -> m.getStatus() == MembershipStatus.ACTIVE && m.getRole() != null && m.getId() != null)
            .map(m -> access(m, companyId, userId));
    }

    private static void validate(Long companyId, UUID userId) {
        if (userId == null) {
            throw CommonErrors.authenticationRequired();
        }
        if (companyId == null || companyId <= 0) {
            throw CommonErrors.invalidCompanyId();
        }
    }

    private static void requireDefined(CompanyPermission permission) {
        // Un permiso ausente es un error de programación: se rechaza en lugar de evaluarse.
        Objects.requireNonNull(permission, "permission");
    }

    /** La misma denegación genérica para cualquier caso de uso que evalúe membresías directamente. */
    public static ServiceException denied() {
        return new ServiceException(ErrorCode.PERMISSION_DENIED, ACCESS_DENIED);
    }
}
