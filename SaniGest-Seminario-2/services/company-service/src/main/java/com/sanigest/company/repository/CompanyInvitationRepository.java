package com.sanigest.company.repository;

import com.sanigest.company.entity.CompanyInvitation;
import com.sanigest.company.enums.status.InvitationStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

/**
 * Access to invitations. These methods authorize nothing: the use cases must first require the active
 * membership and the corresponding permission ({@code MEMBERS_INVITE}, {@code INVITATIONS_READ}, ...).
 * <p>
 * The received emails must be normalized with {@code EmailNormalizer}. Token lookups are always by hash;
 * there is no query by the original token.
 */
public interface CompanyInvitationRepository extends JpaRepository<CompanyInvitation, UUID> {

    Optional<CompanyInvitation> findByTokenHash(String tokenHash);

    long countByCompanyIdAndStatusAndExpiresAtAfter(Long companyId, com.sanigest.company.enums.status.InvitationStatus status, Instant now);

    long countByCompanyIdAndStatusAndRoleAndExpiresAtAfter(Long companyId, InvitationStatus status,
                                                           com.sanigest.company.enums.permission.CompanyRole role, Instant now);

    /**
     * Reads the invitation with {@code SELECT ... FOR UPDATE}: it serializes the acceptances (and future
     * revocations) of a given invitation until the end of the transaction. Use it only within a transaction and
     * without remote calls while the lock is held.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM CompanyInvitation i WHERE i.id = :id")
    Optional<CompanyInvitation> findByIdForUpdate(@Param("id") UUID id);

    /**
     * {@code SELECT ... FOR UPDATE} scoped to the company: revoking, resending and accepting the same
     * invitation are serialized on this row. An id from another company is not found (it is neither locked
     * nor revealed).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM CompanyInvitation i WHERE i.id = :id AND i.company.id = :companyId")
    Optional<CompanyInvitation> findByCompanyIdAndIdForUpdate(@Param("companyId") Long companyId, @Param("id") UUID id);

    /**
     * Administrative list by <b>effective status</b> ({@code filter}): {@code PENDING} = pending and valid;
     * {@code EXPIRED} = marked EXPIRED or pending and expired; {@code ALL} = no status filter. An empty
     * {@code email} does not filter. Always scoped to {@code companyId}.
     */
    @Query("SELECT i FROM CompanyInvitation i WHERE i.company.id = :companyId AND i.role IN :roles "
        + "AND (:email = '' OR i.email = :email) AND ("
        + " :filter = 'ALL'"
        + " OR (:filter = 'PENDING' AND i.status = com.sanigest.company.enums.status.InvitationStatus.PENDING AND i.expiresAt > :now)"
        + " OR (:filter = 'EXPIRED' AND (i.status = com.sanigest.company.enums.status.InvitationStatus.EXPIRED"
        + "     OR (i.status = com.sanigest.company.enums.status.InvitationStatus.PENDING AND i.expiresAt <= :now)))"
        + " OR (:filter = 'ACCEPTED' AND i.status = com.sanigest.company.enums.status.InvitationStatus.ACCEPTED)"
        + " OR (:filter = 'REVOKED' AND i.status = com.sanigest.company.enums.status.InvitationStatus.REVOKED)"
        + " OR (:filter = 'DECLINED' AND i.status = com.sanigest.company.enums.status.InvitationStatus.DECLINED))")
    Page<CompanyInvitation> search(@Param("companyId") Long companyId,
                                   @Param("roles") java.util.Collection<com.sanigest.company.enums.permission.CompanyRole> roles,
                                   @Param("email") String email,
                                   @Param("filter") String filter,
                                   @Param("now") Instant now,
                                   Pageable pageable);

    /** Pending, valid invitations for a normalized email, with the company loaded (no N+1). */
    @Query("SELECT i FROM CompanyInvitation i JOIN FETCH i.company WHERE i.email = :email "
        + "AND i.status = com.sanigest.company.enums.status.InvitationStatus.PENDING AND i.expiresAt > :now "
        + "ORDER BY i.createdAt DESC")
    List<CompanyInvitation> findPendingForRecipient(@Param("email") String email, @Param("now") Instant now,
                                                    Pageable pageable);

    /** Looks up an invitation within a company: it prevents reading another one's invitations by their id. */
    Optional<CompanyInvitation> findByCompanyIdAndId(Long companyId, UUID id);

    Optional<CompanyInvitation> findByCompanyIdAndEmailAndStatus(Long companyId, String email, InvitationStatus status);

    /**
     * Informative prior check. It does not guarantee uniqueness under concurrency: the guarantee is the
     * partial unique index {@code uk_company_invitations_pending_email}.
     */
    boolean existsByCompanyIdAndEmailAndStatus(Long companyId, String email, InvitationStatus status);

    Page<CompanyInvitation> findByCompanyId(Long companyId, Pageable pageable);

    Page<CompanyInvitation> findByCompanyIdAndStatus(Long companyId, InvitationStatus status, Pageable pageable);

    /** Bounded batch of invitations with the given status and expired at {@code now}. */
    List<CompanyInvitation> findByStatusAndExpiresAtLessThanEqual(InvitationStatus status, Instant now, Pageable pageable);
}
