package com.sanigest.company.repository;

import java.sql.Timestamp;
import java.time.Instant;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** {@code company_activity}: one row per company, with the last time a member used it. */
@Repository
public class CompanyActivityRepository {

    private final JdbcClient jdbc;

    public CompanyActivityRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Never goes back: an earlier moment does not replace a later one. */
    public void recordUse(long companyId, Instant at) {
        jdbc.sql("INSERT INTO company_activity (company_id, last_used_at) VALUES (:companyId, :now) "
                + "ON CONFLICT (company_id) DO UPDATE SET last_used_at = GREATEST(company_activity.last_used_at, :now)")
            .param("companyId", companyId).param("now", Timestamp.from(at)).update();
    }
}
