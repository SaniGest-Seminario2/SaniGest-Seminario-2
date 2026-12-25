package com.sanigest.company.repository;

import com.sanigest.company.entity.SubscriptionPayment;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SubscriptionPaymentRepository extends JpaRepository<SubscriptionPayment, UUID> {

    List<SubscriptionPayment> findTop12ByCompanyIdOrderByCreatedAtDesc(Long companyId);

    boolean existsByReference(String reference);
}
