package com.sanigest.company.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import com.sanigest.company.entity.OutboxEvent;
import com.sanigest.company.enums.OutboxStatus;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID>, OutboxEventRepositoryCustom {

    /** Bounded batch of events with the given status whose next attempt is already due. For queries and diagnosis; the publisher claims with {@link #claim}. */
    List<OutboxEvent> findByStatusAndNextAttemptAtLessThanEqual(OutboxStatus status, Instant now, Pageable pageable);

    /** An aggregate's events (few per aggregate), from oldest to most recent. */
    List<OutboxEvent> findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(String aggregateType, String aggregateId);
}
