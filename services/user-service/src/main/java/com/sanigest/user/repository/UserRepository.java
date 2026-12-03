package com.sanigest.user.repository;

import com.sanigest.user.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {
    Optional<User> findByIdentityIssuerAndIdentitySubject(
        String identityIssuer,
        String identitySubject
    );

    boolean existsByIdentityIssuerAndIdentitySubject(
        String identityIssuer,
        String identitySubject
    );
}
