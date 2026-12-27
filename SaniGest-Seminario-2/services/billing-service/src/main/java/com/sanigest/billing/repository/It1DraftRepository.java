package com.sanigest.billing.repository;

import com.sanigest.billing.entity.It1Draft;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface It1DraftRepository extends JpaRepository<It1Draft, UUID> {

    /** @param month {@code AAAA-MM} */
    Optional<It1Draft> findByCompanyIdAndMonth(long companyId, String month);
}
