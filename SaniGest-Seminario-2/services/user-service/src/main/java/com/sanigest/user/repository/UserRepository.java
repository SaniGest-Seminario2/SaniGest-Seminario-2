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
     * Same as {@link #findByIdentityIssuerAndIdentitySubject} but with {@code SELECT ... FOR UPDATE}: it serializes
     * the concurrent synchronizations of the same identity, so that the staleness check ({@code iat}) and the write
     * happen on the last committed state.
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
     * Users in {@code ids} whose "first name last name" or email contain the pattern (already in lowercase and
     * with the wildcards escaped with {@code \}). Always bounded to the IDs: it never goes through users
     * unrelated to the caller.
     */
    @Query("select u from User u where u.id in :ids and ("
        + "lower(concat(u.firstName, ' ', u.lastName)) like :pattern escape '\\' "
        + "or lower(u.email) like :pattern escape '\\')")
    List<User> searchByIds(@Param("ids") Collection<UUID> ids, @Param("pattern") String pattern);

    /**
     * {@code true} if another account already uses the email (canonical comparison, including any legacy row stored
     * with uppercase letters). It only produces a clear error: the real guarantee is the unique constraint of
     * {@code users.email}.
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
