package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.dtos.view.WithholdingRate;
import com.sanigest.purchasing.enums.category.WithholdingConcept;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Withholding rates with their effective date ({@code withholding_rates}): the same for all companies. */
@Repository
public class WithholdingRateRepository {

    private final JdbcClient jdbc;

    public WithholdingRateRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** All of them, the earlier ones too: a payment can be recorded with a past date. */
    public List<WithholdingRate> findAll() {
        return jdbc.sql("SELECT concept, valid_from, rate FROM withholding_rates ORDER BY concept, valid_from")
            .query((resultSet, rowNumber) ->
                new WithholdingRate(WithholdingConcept.valueOf(resultSet.getString("concept")),
                resultSet.getObject("valid_from", LocalDate.class), resultSet.getBigDecimal("rate")))
            .list();
    }

    /** The one in effect that day. */
    public Optional<WithholdingRate> findInForce(WithholdingConcept concept, LocalDate date) {
        return findAll().stream().filter(withholdingRate -> withholdingRate.concept() == concept
            && !withholdingRate.validFrom().isAfter(date))
            .reduce((earlier, later) -> later);
    }
}
