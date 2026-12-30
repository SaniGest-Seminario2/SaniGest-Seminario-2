package com.sanigest.company.service;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Last time a member used each company, for the platform panel. Every service asks here for the permissions of whoever
 * operates, so it is enough to record it in those queries. It is written at most once every {@link #INTERVAL} per company
 * and never makes the operation fail.
 */
@Component
public class CompanyActivity {

    static final Duration INTERVAL = Duration.ofMinutes(10);
    private static final Logger log = LoggerFactory.getLogger(CompanyActivity.class);

    private final JdbcClient jdbc;
    private final Clock clock;
    private final Map<Long, Instant> written = new ConcurrentHashMap<>();

    public CompanyActivity(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public void used(Long companyId) {
        Instant now = clock.instant();
        Instant last = written.get(companyId);
        if (last != null && now.isBefore(last.plus(INTERVAL))) {
            return;
        }
        written.put(companyId, now);
        try {
            jdbc.sql("INSERT INTO company_activity (company_id, last_used_at) VALUES (:companyId, :now) "
                    + "ON CONFLICT (company_id) DO UPDATE SET last_used_at = GREATEST(company_activity.last_used_at, :now)")
                .param("companyId", companyId).param("now", Timestamp.from(now)).update();
        } catch (DataAccessException e) {
            log.warn("No se pudo anotar la actividad: companyId={}, type={}", companyId, e.getClass().getSimpleName());
        }
    }
}
