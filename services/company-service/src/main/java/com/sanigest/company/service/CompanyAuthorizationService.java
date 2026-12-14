package com.sanigest.company.service;

import com.sanigest.company.enums.CompanyPermission;
import com.sanigest.company.enums.MembershipStatus;
import com.sanigest.company.repository.CompanyMembershipRepository;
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
    static final String ACCESS_DENIED = "No tiene permisos para realizar esta operación en la empresa";

    private final CompanyMembershipRepository memberships;

    public CompanyAuthorizationService(CompanyMembershipRepository memberships) {
        this.memberships = memberships;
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
        return findActiveAccess(companyId, userId)
            .filter(access -> access.can(permission))
            .orElseThrow(CompanyAuthorizationService::denied);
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
            .map(m -> new CompanyAccess(m.getId(), companyId, userId, m.getRole()));
    }

    private static void validate(Long companyId, UUID userId) {
        if (userId == null) {
            throw new ServiceException(ErrorCode.UNAUTHENTICATED, "Se requiere autenticación");
        }
        if (companyId == null || companyId <= 0) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "Identificador de empresa inválido");
        }
    }

    private static void requireDefined(CompanyPermission permission) {
        // Un permiso ausente es un error de programación: se rechaza en lugar de evaluarse.
        Objects.requireNonNull(permission, "permission");
    }

    private static ServiceException denied() {
        return new ServiceException(ErrorCode.PERMISSION_DENIED, ACCESS_DENIED);
    }
}
