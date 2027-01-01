package com.sanigest.company.repository;

import com.sanigest.company.dtos.view.MonthClosing;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** {@code month_closings}: rows are only inserted and the company's last one is the current one. */
@Repository
public class MonthClosingRepository {

    private final JdbcClient jdbc;

    public MonthClosingRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<LocalDate> closedThrough(Long companyId) {
        return jdbc.sql("SELECT closed_through FROM month_closings WHERE company_id = :company ORDER BY id DESC LIMIT 1")
            .param("company", companyId).query(LocalDate.class).optional();
    }

    /** The most recent first, without the name of whoever did it. */
    public List<MonthClosing.Event> findLatest(Long companyId, int limit) {
        return jdbc.sql("""
                SELECT closed, month, reason, actor_user_id, occurred_at FROM month_closings
                WHERE company_id = :company ORDER BY id DESC LIMIT :limit""")
            .param("company", companyId).param("limit", limit)
            .query((resultSet, rowNumber) -> new MonthClosing.Event(resultSet.getBoolean("closed"),
                YearMonth.from(resultSet.getObject("month", LocalDate.class)), resultSet.getString("reason"),
                resultSet.getObject("actor_user_id", UUID.class), null,
                resultSet.getObject("occurred_at", OffsetDateTime.class).toInstant()))
            .list();
    }

    public void add(Long companyId, MonthClosing.Event event, LocalDate closedThrough) {
        jdbc.sql("""
                INSERT INTO month_closings (company_id, closed, month, closed_through, reason, actor_user_id, occurred_at)
                VALUES (:company, :closed, :month, :through, :reason, :actor, :at)""")
            .param("company", companyId).param("closed", event.closed()).param("month", event.month().atDay(1))
            .param("through", closedThrough).param("reason", event.reason()).param("actor", event.actorId())
            .param("at", event.occurredAt().atOffset(ZoneOffset.UTC))
            .update();
    }
}
