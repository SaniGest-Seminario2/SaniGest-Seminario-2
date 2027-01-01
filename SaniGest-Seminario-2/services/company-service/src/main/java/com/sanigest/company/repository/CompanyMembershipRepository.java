package com.sanigest.company.repository;

import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.MembershipStatus;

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
     * Locks ({@code SELECT ... FOR UPDATE}) the given users' memberships <b>in this company</b>, in id order. The fixed
     * order avoids deadlocks between operations that lock the actor and the target at once; locking the actor's row
     * prevents their role or status from changing until the commit, so the evaluated authorization is still valid when
     * modifying. Use it only within a transaction and without remote calls.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM CompanyMembership m WHERE m.company.id = :companyId AND m.userId IN :userIds ORDER BY m.id")
    List<CompanyMembership> lockByCompanyIdAndUserIds(@Param("companyId") Long companyId,
                                                       @Param("userIds") Collection<UUID> userIds);

    /** {@code SELECT ... FOR UPDATE} of a specific membership (invitation acceptance). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM CompanyMembership m WHERE m.company.id = :companyId AND m.userId = :userId")
    Optional<CompanyMembership> findByCompanyIdAndUserIdForUpdate(@Param("companyId") Long companyId,
                                                                  @Param("userId") UUID userId);

    /**
     * {@code SELECT ... FOR SHARE} of the actor's membership: a concurrent suspension or role change waits for the
     * commit of the operation being authorized (and an already committed one is seen here).
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT m FROM CompanyMembership m WHERE m.company.id = :companyId AND m.userId = :userId")
    Optional<CompanyMembership> findByCompanyIdAndUserIdForShare(@Param("companyId") Long companyId,
                                                                 @Param("userId") UUID userId);

    /** The user's companies in the given statuses, with the company loaded in the same query (no N+1). */
    @Query("SELECT m FROM CompanyMembership m JOIN FETCH m.company c "
        + "WHERE m.userId = :userId AND m.status IN :statuses ORDER BY c.name ASC, c.id ASC")
    List<CompanyMembership> findWithCompanyByUserIdAndStatusIn(@Param("userId") UUID userId,
                                                               @Param("statuses") Collection<MembershipStatus> statuses,
                                                               Pageable pageable);

    /** A company's members filtered by status and role. Always scoped to {@code companyId}. */
    @Query(value = "SELECT m FROM CompanyMembership m WHERE m.company.id = :companyId "
        + "AND m.status IN :statuses AND m.role IN :roles",
        countQuery = "SELECT count(m) FROM CompanyMembership m WHERE m.company.id = :companyId "
        + "AND m.status IN :statuses AND m.role IN :roles")
    Page<CompanyMembership> searchByCompany(@Param("companyId") Long companyId,
                                            @Param("statuses") Collection<MembershipStatus> statuses,
                                            @Param("roles") Collection<CompanyRole> roles,
                                            Pageable pageable);

    /** User IDs of the members that match the filters (candidates of a search by name or email). */
    @Query("SELECT m.userId FROM CompanyMembership m WHERE m.company.id = :companyId "
        + "AND m.status IN :statuses AND m.role IN :roles")
    List<UUID> findUserIdsByCompany(@Param("companyId") Long companyId,
                                    @Param("statuses") Collection<MembershipStatus> statuses,
                                    @Param("roles") Collection<CompanyRole> roles,
                                    Pageable pageable);

    /** Like {@link #searchByCompany}, further restricted to {@code userIds} (result of the search in User Service). */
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
