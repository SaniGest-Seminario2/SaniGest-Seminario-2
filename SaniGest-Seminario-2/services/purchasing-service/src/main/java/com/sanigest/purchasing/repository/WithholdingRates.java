package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.dtos.WithholdingRate;
import com.sanigest.purchasing.enums.WithholdingConcept;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Tasas de retención con su fecha de vigencia (db/withholdings.sql): las mismas para todas las empresas. */
@Repository
public class WithholdingRates {

    private final JdbcClient jdbc;

    public WithholdingRates(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Todas, también las anteriores: un pago puede registrarse con una fecha pasada. */
    public List<WithholdingRate> all() {
        return jdbc.sql("SELECT concept, valid_from, rate FROM withholding_rates ORDER BY concept, valid_from")
            .query((rs, n) -> new WithholdingRate(WithholdingConcept.valueOf(rs.getString("concept")),
                rs.getObject("valid_from", LocalDate.class), rs.getBigDecimal("rate")))
            .list();
    }

    /** La vigente ese día. */
    public Optional<WithholdingRate> on(WithholdingConcept concept, LocalDate date) {
        return all().stream().filter(r -> r.concept() == concept && !r.validFrom().isAfter(date))
            .reduce((earlier, later) -> later);
    }
}
