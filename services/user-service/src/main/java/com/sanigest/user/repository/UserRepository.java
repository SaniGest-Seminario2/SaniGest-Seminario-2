package com.sanigest.user.repository;

import com.sanigest.user.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {
    Optional<User> findByIdentityIssuerAndIdentitySubject(
            String identityIssuer,
            String identitySubject);

    boolean existsByIdentityIssuerAndIdentitySubject(
            String identityIssuer,
            String identitySubject);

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
                CURRENT_TIMESTAMP,
                CURRENT_TIMESTAMP
            )
            ON CONFLICT (
                identity_issuer,
                identity_subject
            ) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("id") UUID id,
            @Param("issuer") String issuer,
            @Param("subject") String subject,
            @Param("firstName") String firstName,
            @Param("lastName") String lastName,
            @Param("email") String email);
}
