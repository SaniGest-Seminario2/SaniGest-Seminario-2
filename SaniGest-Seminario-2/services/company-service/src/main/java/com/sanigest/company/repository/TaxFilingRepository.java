package com.sanigest.company.repository;

import com.sanigest.company.dtos.view.TaxFilings;
import com.sanigest.company.enums.type.TaxForm;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** {@code tax_filings}: rows are only inserted and the last one of each company, month and form is the current one. */
@Repository
public class TaxFilingRepository {

    /** Without the name of whoever did it. */
    private static final RowMapper<TaxFilings.Event> EVENT = (resultSet, rowNumber) -> new TaxFilings.Event(
        TaxForm.ofCode(resultSet.getString("form")), resultSet.getObject("filed_on", LocalDate.class),
        resultSet.getObject("actor_user_id", UUID.class), null,
        resultSet.getObject("occurred_at", OffsetDateTime.class).toInstant());

    private final JdbcClient jdbc;

    public TaxFilingRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The forms marked as filed, by their code. */
    public List<TaxFilings.Event> findCurrent(Long companyId, YearMonth month) {
        return jdbc.sql("""
                SELECT * FROM (
                    SELECT DISTINCT ON (form) form, filed_on, actor_user_id, occurred_at FROM tax_filings
                    WHERE company_id = :company AND month = :month ORDER BY form, id DESC) latest
                WHERE filed_on IS NOT NULL ORDER BY form""")
            .param("company", companyId).param("month", month.atDay(1)).query(EVENT).list();
    }

    /** The most recent first. */
    public List<TaxFilings.Event> findLatest(Long companyId, YearMonth month, int limit) {
        return jdbc.sql("""
                SELECT form, filed_on, actor_user_id, occurred_at FROM tax_filings
                WHERE company_id = :company AND month = :month ORDER BY id DESC LIMIT :limit""")
            .param("company", companyId).param("month", month.atDay(1)).param("limit", limit).query(EVENT).list();
    }

    public void add(Long companyId, YearMonth month, TaxFilings.Event event) {
        jdbc.sql("""
                INSERT INTO tax_filings (company_id, month, form, filed_on, actor_user_id, occurred_at)
                VALUES (:company, :month, :form, :filedOn, :actor, :at)""")
            .param("company", companyId).param("month", month.atDay(1)).param("form", event.form().code())
            .param("filedOn", event.filedOn(), java.sql.Types.DATE).param("actor", event.actorId())
            .param("at", event.occurredAt().atOffset(ZoneOffset.UTC))
            .update();
    }
}
