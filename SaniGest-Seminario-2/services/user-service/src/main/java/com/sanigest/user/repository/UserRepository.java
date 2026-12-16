package com.sanigest.user.repository;

import com.sanigest.user.entity.User;

import jakarta.persistence.LockModeType;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository
        extends JpaRepository<User, UUID> {

    Optional<User> findByIdentityIssuerAndIdentitySubject(
        String identityIssuer,
        String identitySubject
    );

    /**
     * Igual que {@link #findByIdentityIssuerAndIdentitySubject} pero con {@code SELECT ... FOR UPDATE}: serializa las
     * sincronizaciones concurrentes de la misma identidad, de modo que la comprobación de obsolescencia ({@code iat})
     * y la escritura ocurren sobre el último estado confirmado.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.identityIssuer = :issuer and u.identitySubject = :subject")
    Optional<User> findByIdentityForUpdate(
        @Param("issuer") String issuer,
        @Param("subject") String subject
    );

    boolean existsByIdentityIssuerAndIdentitySubject(
        String identityIssuer,
        String identitySubject
    );

    boolean existsByEmail(String email);

    /**
     * Usuarios de {@code ids} cuyo "nombre apellido" o correo contienen el patrón (ya en minúsculas y con los
     * comodines escapados con {@code \}). Siempre acotado a los IDs: nunca recorre usuarios ajenos al llamador.
     */
    @Query("select u from User u where u.id in :ids and ("
        + "lower(concat(u.firstName, ' ', u.lastName)) like :pattern escape '\\' "
        + "or lower(u.email) like :pattern escape '\\')")
    List<User> searchByIds(@Param("ids") Collection<UUID> ids, @Param("pattern") String pattern);

    /**
     * {@code true} si otra cuenta usa ya el correo (comparación canónica, incluida cualquier fila heredada guardada
     * con mayúsculas). Solo produce un error claro: la garantía real es la restricción única de {@code users.email}.
     */
    @Query("select count(u) > 0 from User u where lower(trim(u.email)) = :email and u.id <> :id")
    boolean existsOtherWithEmail(@Param("email") String canonicalEmail, @Param("id") UUID id);

    @Query("select count(u) > 0 from User u where lower(trim(u.email)) = :email")
    boolean existsByCanonicalEmail(@Param("email") String canonicalEmail);

    @Modifying
    @Query(value = """
        INSERT INTO users (
            id,
            identity_issuer,
            identity_subject,
            first_name,
            last_name,
            email,
            email_verified,
            status,
            identity_synced_at,
            created_at,
            updated_at
        )
        VALUES (
            :id,
            :issuer,
            :subject,
            :firstName,
            :lastName,
            :email,
            true,
            'ACTIVE',
            :issuedAt,
            CURRENT_TIMESTAMP,
            CURRENT_TIMESTAMP
        )
        ON CONFLICT DO NOTHING
        """, nativeQuery = true)
    int insertIfAbsent(
        @Param("id") UUID id,
        @Param("issuer") String issuer,
        @Param("subject") String subject,
        @Param("firstName") String firstName,
        @Param("lastName") String lastName,
        @Param("email") String email,
        @Param("issuedAt") Instant issuedAt
    );
}
