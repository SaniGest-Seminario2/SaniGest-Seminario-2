package com.sanigest.company.repository;

import com.sanigest.company.entity.SubscriptionCheckout;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SubscriptionCheckoutRepository extends JpaRepository<SubscriptionCheckout, UUID> {

    Optional<SubscriptionCheckout> findByIdAndCompanyId(UUID id, Long companyId);
}
