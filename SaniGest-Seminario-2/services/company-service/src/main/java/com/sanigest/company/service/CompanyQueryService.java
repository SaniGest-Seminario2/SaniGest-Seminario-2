package com.sanigest.company.service;

import com.sanigest.company.dtos.CompanyAccess;
import com.sanigest.company.dtos.EffectivePermissions;
import com.sanigest.company.dtos.MembershipView;
import com.sanigest.company.dtos.MyCompanyView;
import com.sanigest.company.dtos.PermissionCheck;
import com.sanigest.company.entity.Company;
import com.sanigest.company.enums.CompanyPermission;
import com.sanigest.company.enums.MembershipStatus;
import com.sanigest.company.enums.SubscriptionPlan;
import com.sanigest.company.policy.CompanyRolePermissions;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.repository.MonthClosingRepository;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Consultas multiempresa del usuario autenticado y autorización distribuida. Solo lectura y sin llamadas remotas:
 * el {@code userId} llega ya resuelto por {@code CurrentUserResolver} (nunca del cliente).
 * <p>
 * Toda consulta se acota a la empresa de la ruta y al actor. Sin membresía se responde con la denegación genérica de
 * {@link CompanyAuthorizationService}: no se revela si la empresa existe.
 */
@Service
public class CompanyQueryService {

    /** Cota defensiva de empresas por usuario en una sola respuesta (sin paginación en el contrato). */
    static final int MAX_COMPANIES = 500;
    static final int MAX_CHECKED_PERMISSIONS = 50;

    private final CompanyRepository companies;
    private final CompanyMembershipRepository memberships;
    private final CompanyAuthorizationService authorization;
    private final MonthClosingRepository closings;

    public CompanyQueryService(CompanyRepository companies, CompanyMembershipRepository memberships,
            CompanyAuthorizationService authorization, MonthClosingRepository closings) {
        this.companies = companies;
        this.memberships = memberships;
        this.authorization = authorization;
        this.closings = closings;
    }

    /** Empresa visible para un miembro ACTIVE con {@code COMPANY_READ}. */
    @Transactional(readOnly = true)
    public Company getCompany(Long companyId, UUID userId) {
        CompanyAccess access = authorization.requirePermission(companyId, userId, CompanyPermission.COMPANY_READ);
        return companies.findById(access.companyId())
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Empresa no encontrada"));
    }

    /**
     * Empresas con membresía ACTIVE o SUSPENDED del usuario (las suspendidas se muestran para que el frontend explique
     * por qué no puede entrar). Las INACTIVE (bajas) no aparecen. Una consulta con JOIN FETCH, sin N+1.
     */
    @Transactional(readOnly = true)
    public List<MyCompanyView> listMyCompanies(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        return memberships.findWithCompanyByUserIdAndStatusIn(userId,
                EnumSet.of(MembershipStatus.ACTIVE, MembershipStatus.SUSPENDED), PageRequest.of(0, MAX_COMPANIES))
            .stream()
            .map(m -> new MyCompanyView(m.getCompany().getId(), m.getCompany().getName(), m.getId(), m.getRole(),
                m.getStatus(), m.getCreatedAt()))
            .toList();
    }

    /** Membresía propia ACTIVE o SUSPENDED. Sin membresía (o dada de baja): denegación genérica. */
    @Transactional(readOnly = true)
    public MembershipView getMyMembership(Long companyId, UUID userId) {
        requireIds(companyId, userId);
        return memberships.findByCompanyIdAndUserId(companyId, userId)
            .filter(m -> m.getStatus() != MembershipStatus.INACTIVE)
            .map(m -> MembershipView.of(m, companyId))
            .orElseThrow(CompanyAuthorizationService::denied);
    }

    /** Permisos efectivos de la membresía ACTIVE (ordenados por nombre). */
    @Transactional(readOnly = true)
    public EffectivePermissions getMyPermissions(Long companyId, UUID userId) {
        CompanyAccess access = authorization.requireActiveMembership(companyId, userId);
        var permissions = CompanyRolePermissions.getPermissions(access.role()).stream().filter(access::can)
            .sorted(Comparator.comparing(Enum::name)).toList();
        return new EffectivePermissions(companyId, access.membershipId(), access.role(), permissions, access.readOnly());
    }

    /**
     * Decide cada permiso solicitado para el actor en la empresa. Sin membresía ACTIVE todas las decisiones son
     * {@code false} y no se indica el motivo (no revela si la empresa existe o si hay una suspensión). Una sola
     * consulta y sin caché: una suspensión o un cambio de rol se aplican a la siguiente comprobación.
     */
    @Transactional(readOnly = true)
    public PermissionCheck checkPermissions(Long companyId, UUID userId, List<CompanyPermission> requested) {
        if (requested == null || requested.isEmpty() || requested.size() > MAX_CHECKED_PERMISSIONS) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT,
                "permissions: Debe indicar entre 1 y " + MAX_CHECKED_PERMISSIONS + " permisos");
        }
        var access = authorization.findActiveAccessFor(companyId, userId);
        var decisions = new LinkedHashMap<CompanyPermission, Boolean>();
        for (CompanyPermission permission : requested) {
            decisions.put(permission, access.map(a -> a.can(permission)).orElse(false));
        }
        return new PermissionCheck(access.map(CompanyAccess::role).orElse(null), decisions,
            access.map(CompanyAccess::plan).map(SubscriptionPlan::maxInvoicesPerMonth).orElse(0),
            access.flatMap(a -> closings.closedThrough(companyId)).orElse(null));
    }

    private static void requireIds(Long companyId, UUID userId) {
        if (userId == null) {
            throw CommonErrors.authenticationRequired();
        }
        if (companyId == null || companyId <= 0) {
            throw CommonErrors.invalidCompanyId();
        }
    }
}
