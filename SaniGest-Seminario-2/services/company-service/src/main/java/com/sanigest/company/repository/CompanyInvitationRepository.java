package com.sanigest.company.repository;

import com.sanigest.company.entity.CompanyInvitation;
import com.sanigest.company.enums.InvitationStatus;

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
 * Acceso a invitaciones. Estos métodos no autorizan nada: los casos de uso deben exigir antes la membresía
 * activa y el permiso correspondiente ({@code MEMBERS_INVITE}, {@code INVITATIONS_READ}, ...).
 * <p>
 * Los correos recibidos deben estar normalizados con {@code EmailNormalizer}. Las búsquedas por token se
 * hacen siempre por su hash; no existe consulta por el token original.
 */
public interface CompanyInvitationRepository extends JpaRepository<CompanyInvitation, UUID> {

    Optional<CompanyInvitation> findByTokenHash(String tokenHash);

    long countByCompanyIdAndStatusAndExpiresAtAfter(Long companyId, com.sanigest.company.enums.InvitationStatus status, Instant now);

    long countByCompanyIdAndStatusAndRoleAndExpiresAtAfter(Long companyId, InvitationStatus status,
                                                           com.sanigest.company.enums.CompanyRole role, Instant now);

    /**
     * Lee la invitación con {@code SELECT ... FOR UPDATE}: serializa las aceptaciones (y futuras revocaciones) de
     * una misma invitación hasta el fin de la transacción. Usar solo dentro de una transacción y sin llamadas
     * remotas mientras el bloqueo está tomado.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM CompanyInvitation i WHERE i.id = :id")
    Optional<CompanyInvitation> findByIdForUpdate(@Param("id") UUID id);

    /**
     * {@code SELECT ... FOR UPDATE} acotado a la empresa: revocar, reenviar y aceptar la misma invitación se
     * serializan sobre esta fila. Un id de otra empresa no se encuentra (no se bloquea ni se revela).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM CompanyInvitation i WHERE i.id = :id AND i.company.id = :companyId")
    Optional<CompanyInvitation> findByCompanyIdAndIdForUpdate(@Param("companyId") Long companyId, @Param("id") UUID id);

    /**
     * Listado administrativo por <b>estado efectivo</b> ({@code filter}): {@code PENDING} = pendiente y vigente;
     * {@code EXPIRED} = marcada EXPIRED o pendiente vencida; {@code ALL} = sin filtro de estado. {@code email} vacío
     * no filtra. Siempre acotado a {@code companyId}.
     */
    @Query("SELECT i FROM CompanyInvitation i WHERE i.company.id = :companyId AND i.role IN :roles "
        + "AND (:email = '' OR i.email = :email) AND ("
        + " :filter = 'ALL'"
        + " OR (:filter = 'PENDING' AND i.status = com.sanigest.company.enums.InvitationStatus.PENDING AND i.expiresAt > :now)"
        + " OR (:filter = 'EXPIRED' AND (i.status = com.sanigest.company.enums.InvitationStatus.EXPIRED"
        + "     OR (i.status = com.sanigest.company.enums.InvitationStatus.PENDING AND i.expiresAt <= :now)))"
        + " OR (:filter = 'ACCEPTED' AND i.status = com.sanigest.company.enums.InvitationStatus.ACCEPTED)"
        + " OR (:filter = 'REVOKED' AND i.status = com.sanigest.company.enums.InvitationStatus.REVOKED)"
        + " OR (:filter = 'DECLINED' AND i.status = com.sanigest.company.enums.InvitationStatus.DECLINED))")
    Page<CompanyInvitation> search(@Param("companyId") Long companyId,
                                   @Param("roles") java.util.Collection<com.sanigest.company.enums.CompanyRole> roles,
                                   @Param("email") String email,
                                   @Param("filter") String filter,
                                   @Param("now") Instant now,
                                   Pageable pageable);

    /** Invitaciones pendientes y vigentes para un correo normalizado, con la empresa cargada (sin N+1). */
    @Query("SELECT i FROM CompanyInvitation i JOIN FETCH i.company WHERE i.email = :email "
        + "AND i.status = com.sanigest.company.enums.InvitationStatus.PENDING AND i.expiresAt > :now "
        + "ORDER BY i.createdAt DESC")
    List<CompanyInvitation> findPendingForRecipient(@Param("email") String email, @Param("now") Instant now,
                                                    Pageable pageable);

    /** Busca una invitación dentro de una empresa: impide leer invitaciones de otra por su id. */
    Optional<CompanyInvitation> findByCompanyIdAndId(Long companyId, UUID id);

    Optional<CompanyInvitation> findByCompanyIdAndEmailAndStatus(Long companyId, String email, InvitationStatus status);

    /**
     * Comprobación previa informativa. No garantiza unicidad bajo concurrencia: la garantía es el índice
     * único parcial {@code uk_company_invitations_pending_email}.
     */
    boolean existsByCompanyIdAndEmailAndStatus(Long companyId, String email, InvitationStatus status);

    Page<CompanyInvitation> findByCompanyId(Long companyId, Pageable pageable);

    Page<CompanyInvitation> findByCompanyIdAndStatus(Long companyId, InvitationStatus status, Pageable pageable);

    /** Lote acotado de invitaciones con el estado dado y vencidas en {@code now}. */
    List<CompanyInvitation> findByStatusAndExpiresAtLessThanEqual(InvitationStatus status, Instant now, Pageable pageable);
}
