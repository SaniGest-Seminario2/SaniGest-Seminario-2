package com.sanigest.company.repository;

import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.MembershipStatus;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CompanyMembershipRepository extends JpaRepository<CompanyMembership, UUID> {

    Optional<CompanyMembership> findByCompanyIdAndUserId(Long companyId, UUID userId);

    boolean existsByCompanyIdAndUserId(Long companyId, UUID userId);

    List<CompanyMembership> findByUserIdAndStatus(UUID userId, MembershipStatus status);

    Page<CompanyMembership> findByCompanyId(Long companyId, Pageable pageable);

    Optional<CompanyMembership> findByCompanyIdAndUserIdAndStatus(Long companyId, UUID userId, MembershipStatus status);

    boolean existsByCompanyIdAndUserIdAndStatus(Long companyId, UUID userId, MembershipStatus status);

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
