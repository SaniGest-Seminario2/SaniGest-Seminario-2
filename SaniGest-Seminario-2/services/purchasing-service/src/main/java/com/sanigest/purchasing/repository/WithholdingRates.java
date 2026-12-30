package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.dtos.WithholdingRate;
import com.sanigest.purchasing.enums.WithholdingConcept;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Withholding rates with their effective date ({@code withholding_rates}): the same for all companies. */
@Repository
public class WithholdingRates {

    private final JdbcClient jdbc;

    public WithholdingRates(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** All of them, the earlier ones too: a payment can be recorded with a past date. */
    public List<WithholdingRate> all() {
        return jdbc.sql("SELECT concept, valid_from, rate FROM withholding_rates ORDER BY concept, valid_from")
            .query((rs, n) -> new WithholdingRate(WithholdingConcept.valueOf(rs.getString("concept")),
                rs.getObject("valid_from", LocalDate.class), rs.getBigDecimal("rate")))
            .list();
    }

    /** The one in effect that day. */
    public Optional<WithholdingRate> on(WithholdingConcept concept, LocalDate date) {
        return all().stream().filter(r -> r.concept() == concept && !r.validFrom().isAfter(date))
            .reduce((earlier, later) -> later);
    }
}
