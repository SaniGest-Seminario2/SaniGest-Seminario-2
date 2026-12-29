package com.sanigest.company.policy;

import static com.sanigest.company.enums.CompanyRole.*;

import com.sanigest.company.enums.CompanyRole;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

/**
 * Qué roles puede asignar cada rol empresarial. Es independiente de {@link CompanyRolePermissions}: tener
 * {@code MEMBERS_INVITE} o {@code MEMBERS_UPDATE_ROLE} indica que el actor puede ejecutar la acción, no
 * a qué roles puede llevar a otro usuario.
 * <ul>
 *   <li>OWNER no se asigna nunca por delegación: la propiedad nace con la empresa o con un futuro proceso
 *       explícito de transferencia.</li>
 *   <li>Solo OWNER asigna ADMIN; ADMIN no puede crear pares ni superiores.</li>
 *   <li>Denegación por defecto: un rol ausente de la tabla, o nulo, no delega nada. No se usa
 *       {@code ordinal()} ni el orden de declaración como jerarquía.</li>
 * </ul>
 * Es reutilizable para otras asignaciones de rol, pero no sustituye las reglas específicas de cada caso de
 * uso (autoelevación, último OWNER, etc.). Sin estado y sin acceso a base de datos.
 */
@Component
public class CompanyRoleDelegationPolicy {

    static final String DELEGATION_DENIED = "No tienes permisos para asignar el rol solicitado";

    private static final Set<CompanyRole> OPERATIONAL_ROLES = Set.of(BILLER, CASHIER, SELLER, PURCHASING_MANAGER, ACCOUNTANT, VIEWER);

    private static final Map<CompanyRole, Set<CompanyRole>> DELEGABLE = build();

    private static Map<CompanyRole, Set<CompanyRole>> build() {
        var policy = new EnumMap<CompanyRole, Set<CompanyRole>>(CompanyRole.class);
        policy.put(OWNER, Set.of(ADMIN, BILLER, CASHIER, SELLER, PURCHASING_MANAGER, ACCOUNTANT, VIEWER));
        policy.put(ADMIN, OPERATIONAL_ROLES);
        policy.put(BILLER, Set.of());
        policy.put(CASHIER, Set.of());
        policy.put(SELLER, Set.of());
        policy.put(PURCHASING_MANAGER, Set.of());
        policy.put(ACCOUNTANT, Set.of());
        policy.put(VIEWER, Set.of());
        return Map.copyOf(policy);
    }

    /** Roles que {@code actorRole} puede asignar. Conjunto inmutable; vacío si el rol es nulo o desconocido. */
    public Set<CompanyRole> getDelegableRoles(CompanyRole actorRole) {
        return actorRole == null ? Set.of() : DELEGABLE.getOrDefault(actorRole, Set.of());
    }

    public boolean canDelegate(CompanyRole actorRole, CompanyRole targetRole) {
        return targetRole != null && targetRole != OWNER && getDelegableRoles(actorRole).contains(targetRole);
    }

    /**
     * @throws ServiceException INVALID_ARGUMENT si el rol objetivo es nulo u OWNER (no asignable por nadie);
     *                          PERMISSION_DENIED si el actor no puede delegarlo
     */
    public void requireDelegableRole(CompanyRole actorRole, CompanyRole targetRole) {
        if (targetRole == null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "El rol es obligatorio");
        }
        if (targetRole == OWNER) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "El rol OWNER no puede asignarse por delegación");
        }
        if (!canDelegate(actorRole, targetRole)) {
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, DELEGATION_DENIED);
        }
    }
}
