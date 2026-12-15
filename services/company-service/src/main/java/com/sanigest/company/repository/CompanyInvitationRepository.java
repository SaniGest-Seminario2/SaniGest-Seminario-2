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

    /**
     * Lee la invitación con {@code SELECT ... FOR UPDATE}: serializa las aceptaciones (y futuras revocaciones) de
     * una misma invitación hasta el fin de la transacción. Usar solo dentro de una transacción y sin llamadas
     * remotas mientras el bloqueo está tomado.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM CompanyInvitation i WHERE i.id = :id")
    Optional<CompanyInvitation> findByIdForUpdate(@Param("id") UUID id);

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
