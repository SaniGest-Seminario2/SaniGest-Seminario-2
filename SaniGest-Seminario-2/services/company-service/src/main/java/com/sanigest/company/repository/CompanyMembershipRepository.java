package com.sanigest.company.repository;

import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.MembershipStatus;

import com.sanigest.company.enums.CompanyRole;

import jakarta.persistence.LockModeType;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CompanyMembershipRepository extends JpaRepository<CompanyMembership, UUID> {

    Optional<CompanyMembership> findByCompanyIdAndUserId(Long companyId, UUID userId);

    boolean existsByCompanyIdAndUserId(Long companyId, UUID userId);

    long countByCompanyIdAndStatus(Long companyId, MembershipStatus status);

    long countByCompanyIdAndStatusAndRole(Long companyId, MembershipStatus status, CompanyRole role);

    List<CompanyMembership> findByUserIdAndStatus(UUID userId, MembershipStatus status);

    Page<CompanyMembership> findByCompanyId(Long companyId, Pageable pageable);

    Optional<CompanyMembership> findByCompanyIdAndUserIdAndStatus(Long companyId, UUID userId, MembershipStatus status);

    boolean existsByCompanyIdAndUserIdAndStatus(Long companyId, UUID userId, MembershipStatus status);

    /**
     * Bloquea ({@code SELECT ... FOR UPDATE}) las membresías de los usuarios dados <b>en esta empresa</b>, en orden de
     * id. El orden fijo evita interbloqueos entre operaciones que bloquean al actor y al objetivo a la vez; bloquear la
     * fila del actor impide que su rol o estado cambie hasta el commit, de modo que la autorización evaluada sigue
     * vigente al modificar. Usar solo dentro de una transacción y sin llamadas remotas.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM CompanyMembership m WHERE m.company.id = :companyId AND m.userId IN :userIds ORDER BY m.id")
    List<CompanyMembership> lockByCompanyIdAndUserIds(@Param("companyId") Long companyId,
                                                       @Param("userIds") Collection<UUID> userIds);

    /** {@code SELECT ... FOR UPDATE} de una membresía concreta (aceptación de invitación). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM CompanyMembership m WHERE m.company.id = :companyId AND m.userId = :userId")
    Optional<CompanyMembership> findByCompanyIdAndUserIdForUpdate(@Param("companyId") Long companyId,
                                                                  @Param("userId") UUID userId);

    /**
     * {@code SELECT ... FOR SHARE} de la membresía del actor: una suspensión o un cambio de rol concurrentes esperan
     * al commit de la operación que se está autorizando (y una ya confirmada se ve aquí).
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT m FROM CompanyMembership m WHERE m.company.id = :companyId AND m.userId = :userId")
    Optional<CompanyMembership> findByCompanyIdAndUserIdForShare(@Param("companyId") Long companyId,
                                                                 @Param("userId") UUID userId);

    /** Empresas del usuario en los estados dados, con la empresa cargada en la misma consulta (sin N+1). */
    @Query("SELECT m FROM CompanyMembership m JOIN FETCH m.company c "
        + "WHERE m.userId = :userId AND m.status IN :statuses ORDER BY c.name ASC, c.id ASC")
    List<CompanyMembership> findWithCompanyByUserIdAndStatusIn(@Param("userId") UUID userId,
                                                               @Param("statuses") Collection<MembershipStatus> statuses,
                                                               Pageable pageable);

    /** Miembros de una empresa filtrados por estado y rol. Siempre acotado a {@code companyId}. */
    @Query(value = "SELECT m FROM CompanyMembership m WHERE m.company.id = :companyId "
        + "AND m.status IN :statuses AND m.role IN :roles",
        countQuery = "SELECT count(m) FROM CompanyMembership m WHERE m.company.id = :companyId "
        + "AND m.status IN :statuses AND m.role IN :roles")
    Page<CompanyMembership> searchByCompany(@Param("companyId") Long companyId,
                                            @Param("statuses") Collection<MembershipStatus> statuses,
                                            @Param("roles") Collection<CompanyRole> roles,
                                            Pageable pageable);

    /** IDs de usuario de los miembros que cumplen los filtros (candidatos de una búsqueda por nombre o correo). */
    @Query("SELECT m.userId FROM CompanyMembership m WHERE m.company.id = :companyId "
        + "AND m.status IN :statuses AND m.role IN :roles")
    List<UUID> findUserIdsByCompany(@Param("companyId") Long companyId,
                                    @Param("statuses") Collection<MembershipStatus> statuses,
                                    @Param("roles") Collection<CompanyRole> roles,
                                    Pageable pageable);

    /** Como {@link #searchByCompany}, restringido además a {@code userIds} (resultado de la búsqueda en User Service). */
    @Query(value = "SELECT m FROM CompanyMembership m WHERE m.company.id = :companyId "
        + "AND m.status IN :statuses AND m.role IN :roles AND m.userId IN :userIds",
        countQuery = "SELECT count(m) FROM CompanyMembership m WHERE m.company.id = :companyId "
        + "AND m.status IN :statuses AND m.role IN :roles AND m.userId IN :userIds")
    Page<CompanyMembership> searchByCompanyAndUserIds(@Param("companyId") Long companyId,
                                                      @Param("statuses") Collection<MembershipStatus> statuses,
                                                      @Param("roles") Collection<CompanyRole> roles,
                                                      @Param("userIds") Collection<UUID> userIds,
                                                      Pageable pageable);

    default List<CompanyMembership> findActiveByUserId(UUID userId) {
        return findByUserIdAndStatus(userId, MembershipStatus.ACTIVE);
    }

    default Optional<CompanyMembership> findActiveByCompanyIdAndUserId(Long companyId, UUID userId) {
        return findByCompanyIdAndUserIdAndStatus(companyId, userId, MembershipStatus.ACTIVE);
    }

    default boolean hasActiveMembership(Long companyId, UUID userId) {
        return existsByCompanyIdAndUserIdAndStatus(companyId, userId, MembershipStatus.ACTIVE);
    }
}
