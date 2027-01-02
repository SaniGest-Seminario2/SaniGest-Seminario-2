package com.sanigest.company.service;

import com.sanigest.company.repository.CompanyActivityRepository;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/**
 * Last time a member used each company, for the platform panel. Every service asks here for the permissions of whoever
 * operates, so it is enough to record it in those queries. It is written at most once every {@link #INTERVAL} per company
 * and never makes the operation fail.
 */
@Component
public class CompanyActivityService {

    static final Duration INTERVAL = Duration.ofMinutes(10);
    private static final Logger log = LoggerFactory.getLogger(CompanyActivityService.class);

    private final CompanyActivityRepository repository;
    private final Clock clock;
    private final Map<Long, Instant> written = new ConcurrentHashMap<>();

    public CompanyActivityService(CompanyActivityRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    public void recordUse(Long companyId) {
        Instant now = clock.instant();
        Instant last = written.get(companyId);
        if (last != null && now.isBefore(last.plus(INTERVAL))) {
            return;
        }
        written.put(companyId, now);
        try {
            repository.recordUse(companyId, now);
        } catch (DataAccessException exception) {
            log.warn("Could not record the activity: companyId={}, type={}", companyId,
                exception.getClass().getSimpleName());
        }
    }
}
